package com.kyle.planner.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import app.cash.sqldelight.db.SqlDriver
import com.kyle.planner.data.repo.toChange
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.TimeEntry
import com.kyle.planner.domain.time.DeviceIdProvider
import com.kyle.planner.domain.time.IdGenerator
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.DELETED_FIELD
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.sync.HlcClock
import com.kyle.planner.sync.ReceiveResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The only way to change data. Every write runs in one database transaction, ticks the hybrid logical
 * clock, appends field-level change rows and updates the tables; listeners are notified after commit.
 */
@Suppress("TooManyFunctions") // every write and its Undo go through one lock and one clock
class Writer(
    private val db: PlannerDatabase,
    private val driver: SqlDriver,
    private val ids: IdGenerator,
    deviceIds: DeviceIdProvider,
    private val physicalMs: () -> Long,
    private val context: CoroutineContext,
) {
    private val mutex = Mutex()
    private val applier = DbApplier(db, driver)

    private val clock: HlcClock =
        db.transactionWithResult {
            val deviceId = deviceIds.deviceId()
            db.metaQueries.insertIfAbsent(deviceId)
            val persisted =
                db.metaQueries
                    .select()
                    .executeAsOne()
                    .last_hlc
                    ?.let { Hlc.decode(it) }
            HlcClock(deviceId, physicalMs, persisted = persisted)
        }

    val deviceId: String get() = clock.deviceId

    /** What [undo] and [redo] can take back: every [write] of this session. */
    val history = UndoHistory()

    private val rows = RowStates(db, driver)

    /** True while the stored clock is more than a day ahead of this device's clock (behaviour-rules §9). */
    val clockWarning: Flow<Boolean> =
        combine(
            db.metaQueries
                .select()
                .asFlow()
                .mapToOne(context),
            ticks(CLOCK_WARNING_PERIOD),
        ) { meta, _ ->
            val wall = meta.last_hlc?.let { Hlc.decode(it) }?.wallMs ?: Long.MIN_VALUE
            wall > physicalMs() + HlcClock.DEFAULT_MAX_DRIFT_MS
        }.distinctUntilChanged()

    /** A change made by the user: it goes into [history], and takes redo away if it changed anything. */
    suspend fun <R> write(block: (Tx) -> R): R {
        val group = currentCoroutineContext()[StepGroup]?.group
        var diffs = emptyList<RowDiff>()
        var marks: Marks = emptyMap()
        return locked(committed = { history.record(diffs, group, marks) }) { touched ->
            val recorder = Recorder(db, rows)
            block(Tx(WriteScope(touched, recorder), db, ::now)).also {
                diffs = recorder.diffs()
                marks = recorder.marks()
            }
        }
    }

    /**
     * Runs [block], whose writes one Undo takes back together. Writes under an equal [group] join the latest step
     * even when they are made later (the autosaves of one text field); redo, undo or another change ends that.
     */
    suspend fun <R> asOneStep(
        group: Any = Any(),
        block: suspend () -> R,
    ): R = if (currentCoroutineContext()[StepGroup] != null) block() else withContext(StepGroup(group)) { block() }

    /** Takes the latest step back, as one ordinary change. */
    suspend fun undo(): ReplayResult = replay(undo = true)

    /** Makes the step last undone again. */
    suspend fun redo(): ReplayResult = replay(undo = false)

    private suspend fun replay(undo: Boolean): ReplayResult {
        var entry: HistoryEntry? = null
        var result = ReplayResult.NOTHING
        return locked(committed = { entry?.let { history.replayed(it, undo, result == ReplayResult.DONE) } }) { touched ->
            entry = history.next(undo)
            entry?.let { result = Replay(db, rows, WriteScope(touched), undo).run(it.step, it.marks) }
            result
        }
    }

    private class StepGroup(
        val group: Any,
    ) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<StepGroup>
    }

    /** Applies remote changes with the same validators as local writes; one outcome per change. */
    suspend fun applyRemote(changes: List<Change>): List<ApplyOutcome> =
        transact { touched ->
            retry(touched)
            changes.map { applyOne(it, touched) }
        }

    suspend fun retryQuarantined(): List<ApplyOutcome> = transact(::retry)

    suspend fun lastHlc(): Hlc = mutex.withLock { clock.last }

    fun retry(touched: MutableSet<String>): List<ApplyOutcome> =
        db.changeLogQueries
            .selectQuarantined()
            .executeAsList()
            .map { receiveAndApply(it.toChange(), LogState.QUARANTINED, touched) }

    private fun applyOne(
        change: Change,
        touched: MutableSet<String>,
    ): ApplyOutcome {
        val state = if (Entities.problem(change.key, change.value) == null) applier.state(change) else null
        return when (state) {
            null -> ApplyOutcome.REJECTED
            LogState.APPLIED -> ApplyOutcome.DUPLICATE
            else -> receiveAndApply(change, state, touched)
        }
    }

    private fun receiveAndApply(
        change: Change,
        state: LogState,
        touched: MutableSet<String>,
    ): ApplyOutcome {
        if (clock.receive(change.hlc) !is ReceiveResult.Accepted) {
            if (state == LogState.ABSENT) applier.log(change, applied = false)
            return ApplyOutcome.QUARANTINED
        }
        if (state == LogState.ABSENT) applier.log(change, applied = true) else applier.markApplied(change)
        return applier.merge(change, touched).also { if (it == ApplyOutcome.WON) afterRemoteWin(change, touched) }
    }

    /** A remote item delete stops a timer this device started on that item, at the delete's clock time. */
    private fun afterRemoteWin(
        change: Change,
        touched: MutableSet<String>,
    ) {
        val key = change.key
        if (key.entity != ItemSpec.entity || key.field != DELETED_FIELD || change.value != JsonPrimitive(true)) return
        val at = Instant.fromEpochMilliseconds(change.hlc.wallMs)
        Tx(WriteScope(touched), db, ::now).timeEntries.stopRunning(at) { entry: TimeEntry ->
            val startedBy = applier.winner(FieldKey(TimeEntrySpec.entity, entry.id, TimeEntrySpec.startedAt.field))
            OccurrenceId.parseOrNull(entry.occurrenceId)?.first == key.entityId && startedBy?.deviceId == clock.deviceId
        }
    }

    fun now(): Instant = Instant.fromEpochMilliseconds(physicalMs())

    /**
     * Runs [body] in one transaction under the writer lock; [body] collects the tables it touched. Not a user change
     * (the purge, sync): nothing goes into [history].
     */
    suspend fun <R> transact(body: (MutableSet<String>) -> R): R = locked(body = body)

    /** [committed] runs under the lock once the transaction has committed, even if the caller has been cancelled. */
    private suspend fun <R> locked(
        committed: () -> Unit = {},
        body: (MutableSet<String>) -> R,
    ): R =
        mutex.withLock {
            withContext(context) {
                val done =
                    db.transactionWithResult {
                        val touched = linkedSetOf<String>()
                        val result = body(touched)
                        db.metaQueries.updateLastHlc(clock.last.encode())
                        afterCommit { touched.forEach { driver.notifyListeners(it) } }
                        result
                    }
                committed()
                done
            }
        }

    inner class WriteScope internal constructor(
        private val touched: MutableSet<String>,
        private val recorder: Recorder? = null,
    ) {
        /** Writes [fields] of one entity as local changes; refuses values a remote change could not carry. */
        internal fun put(
            spec: EntitySpec,
            entityId: String,
            fields: Fields,
        ) {
            for ((column, value) in fields) {
                require(spec.column(column.field) === column) { "${column.field} is not a field of ${spec.entity}" }
                Entities.problem(FieldKey(spec.entity, entityId, column.field), value)?.let {
                    throw IllegalArgumentException("refused local write: $it")
                }
            }
            recorder?.touch(RowKey(spec, entityId))
            for ((column, value) in fields) change(FieldKey(spec.entity, entityId, column.field), value)
        }

        /** The winning value of every field of one entity, marks included. */
        internal fun stored(
            spec: EntitySpec,
            entityId: String,
        ): Map<String, JsonElement> = applier.storedValues(spec.entity, entityId)

        /** Logs [field], which is no column, for a row: only its clock holds it (see [UNDONE_FIELD], [DELETED_SINCE_FIELD]). */
        internal fun mark(
            spec: EntitySpec,
            entityId: String,
            field: String,
            value: JsonElement,
        ) {
            recorder?.touchMark(MarkKey(RowKey(spec, entityId), field))
            change(FieldKey(spec.entity, entityId, field), value)
            // no column is written, but what is shown may change
            touched += spec.table
        }

        private fun change(
            key: FieldKey,
            value: JsonElement,
        ) {
            val hlc = clock.tick()
            val change = Change(ids.newId(), hlc.deviceId, hlc, key, value)
            check(!db.changeLogQueries.containsId(change.id).executeAsOne()) { "IdGenerator reused change id ${change.id}" }
            applier.log(change, applied = true)
            applier.merge(change, touched)
        }

        /**
         * Writes only the fields of [next] that differ from what is stored (or, if never stored, from [shown]). A field
         * that [shown] has and [next] no longer mentions has been cleared and is written as null.
         */
        internal fun putChanged(
            spec: EntitySpec,
            entityId: String,
            shown: Fields,
            next: Fields,
        ) {
            val stored = applier.storedValues(spec.entity, entityId)
            val cleared = (shown.keys - next.keys).associateWith { JsonNull }
            put(spec, entityId, (next + cleared).filter { (column, value) -> (stored[column.field] ?: shown[column]) != value })
        }
    }

    companion object {
        val CLOCK_WARNING_PERIOD: Duration = 60.seconds

        fun ticks(period: Duration): Flow<Unit> =
            flow {
                while (currentCoroutineContext().isActive) {
                    emit(Unit)
                    delay(period)
                }
            }
    }
}
