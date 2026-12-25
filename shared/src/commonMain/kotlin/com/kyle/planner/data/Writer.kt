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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The only way to change data. Every write runs in one database transaction, ticks the hybrid logical
 * clock, appends field-level change rows and updates the tables; listeners are notified after commit.
 */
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

    suspend fun <R> write(block: (Tx) -> R): R = transact { touched -> block(Tx(WriteScope(touched), db, ::now)) }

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

    /** Runs [body] in one transaction under the writer lock; [body] collects the tables it touched. */
    suspend fun <R> transact(body: (MutableSet<String>) -> R): R =
        mutex.withLock {
            withContext(context) {
                db.transactionWithResult {
                    val touched = linkedSetOf<String>()
                    val result = body(touched)
                    db.metaQueries.updateLastHlc(clock.last.encode())
                    afterCommit { touched.forEach { driver.notifyListeners(it) } }
                    result
                }
            }
        }

    inner class WriteScope(
        private val touched: MutableSet<String>,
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
            for ((column, value) in fields) {
                val hlc = clock.tick()
                val change = Change(ids.newId(), hlc.deviceId, hlc, FieldKey(spec.entity, entityId, column.field), value)
                check(!db.changeLogQueries.containsId(change.id).executeAsOne()) { "IdGenerator reused change id ${change.id}" }
                applier.log(change, applied = true)
                applier.merge(change, touched)
            }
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
