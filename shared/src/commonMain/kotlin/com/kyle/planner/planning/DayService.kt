package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.TimeEntry
import com.kyle.planner.domain.time.DayClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.time.Duration.Companion.seconds

/** Today / day view: observe a day, tick, snooze (move to date), Undo move, and the per-line timer. */
class DayService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val clock = planner.dayClock

    /** The plan for [date], re-emitted whenever any table it reads changes. */
    fun observeDay(date: LocalDate): Flow<DayPlan> {
        val (from, to) = weekOf(date)
        return store.observe(from, to).map { clock.plan(it, date) }
    }

    /** Today's plan; follows the logical day, so it rolls over at the configured day start. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeToday(): Flow<DayPlan> = observeTodayDate().flatMapLatest { observeDay(it) }

    /** The logical today, re-checked every [ROLLOVER_CHECK] and whenever settings change. */
    fun observeTodayDate(): Flow<LocalDate> =
        combine(
            flow {
                while (currentCoroutineContext().isActive) {
                    emit(Unit)
                    delay(ROLLOVER_CHECK)
                }
            },
            planner.settings.observe(),
        ) { _, settings -> clock.today(settings) }.distinctUntilChanged()

    suspend fun day(date: LocalDate): DayPlan =
        withContext(planner.context) {
            val (from, to) = weekOf(date)
            clock.plan(store.load(from, to), date)
        }

    /** Sets [status] on the line (a tick writes status and `completed_at` together). */
    suspend fun setStatus(
        itemId: String,
        date: LocalDate,
        status: OccurrenceStatus,
    ): Occurrence =
        planner.writer.write { write ->
            val (from, to) = weekOf(date)
            val data = store.load(from, to)
            val item = requireNotNull(data.itemsById[itemId]) { "no live item $itemId" }
            // a later tick or untick replaces what an import stated about the task; skip and unskip say nothing about it
            // (not even a skip of a ticked day: other days may still be ticked)
            val wasDone = Entries.of(data, itemId, date)?.occurrence?.status == OccurrenceStatus.DONE
            val unticked = status == OccurrenceStatus.OPEN && wasDone
            if (item.doneOverride != null && (status == OccurrenceStatus.DONE || unticked)) {
                write.items.update(itemId) { it.copy(doneOverride = status == OccurrenceStatus.DONE) }
            }
            DayEdits.status(data, item, date, status, clock.now()).also { write.writeOccurrence(it) }
        }

    /**
     * Snooze / move to date: the line becomes MOVED, a copy is placed on [to] (storing the lines it pushed), and a
     * running timer on the source stops at the move instant. Moving back to the original day is an Undo move. With
     * [frame] the line arrives at that time instead of its own (after an Undo move it is then given that time).
     */
    suspend fun moveToDate(
        itemId: String,
        from: LocalDate,
        to: LocalDate,
        frame: TimeFrame? = null,
    ): MoveResult =
        planner.writer.write { write ->
            val (start, end) = windowOf(from, to)
            val data = store.load(start, end)
            when (val result = DayEdits.move(data, itemId, from, to, frame)) {
                is MoveResult.Moved -> {
                    val placement = write.createPlaced(data, to, listOf(result.target))
                    val source = result.source.copy(pushed = Lines.pushedBy(data, placement))
                    write.writeOccurrence(source)
                    write.stopTimersOn(data, source.id, clock.now())
                    val target = placement.created.single()
                    write.noteCovered(target.id, from, data.removedOn(to)[itemId])
                    MoveResult.Moved(source, target)
                }
                is MoveResult.Undone -> {
                    write.applyUndo(data, result.undo, clock.now())
                    if (frame != null) {
                        Timeline
                            .setTimeFrame(store.load(start, end), to, itemId, frame.start, frame.minutes)
                            .forEach { write.writeOccurrence(it) }
                    }
                    result
                }
                else -> result
            }
        }

    /** Undo move for the MOVED line of [itemId] on [date]; false if it is refused (the moved-to line was touched). */
    suspend fun undoMove(
        itemId: String,
        date: LocalDate,
    ): Boolean =
        planner.writer.write { write ->
            val (f, t) = weekOf(date)
            val movedTo = Entries.of(store.load(f, t), itemId, date)?.occurrence?.movedTo
            val (f2, t2) = windowOf(date, movedTo ?: date)
            val data = store.load(f2, t2)
            val undo = DayEdits.undoMove(data, itemId, date)
            if (undo != null) write.applyUndo(data, undo, clock.now())
            undo != null
        }

    suspend fun moveToTomorrow(
        itemId: String,
        from: LocalDate,
    ): MoveResult = moveToDate(itemId, from, from.plus(1, DateTimeUnit.DAY))

    suspend fun startTimer(
        itemId: String,
        date: LocalDate,
    ): TimeEntry =
        planner.writer.write { write ->
            val (f, t) = weekOf(date)
            DayEdits.checkNotMoved(store.load(f, t), itemId, date)
            write.timeEntries.start(planner.ids.newId(), OccurrenceId.of(itemId, date), clock.now())
        }

    suspend fun stopTimer(entryId: String): TimeEntry? = planner.writer.write { it.timeEntries.stop(entryId, clock.now()) }

    companion object {
        val ROLLOVER_CHECK = 30.seconds
    }
}

/** Builds the [DayPlan] for [date] using this clock's today and now. */
fun DayClock.plan(
    data: PlanningData,
    date: LocalDate,
): DayPlan = DayPlanner.plan(data, date, today(data.settings), now())
