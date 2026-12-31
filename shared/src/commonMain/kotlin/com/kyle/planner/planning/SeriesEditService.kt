package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.data.Tx
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.SeriesValues
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Changes to a repeating item that ask which days they apply to (D70). Each call is one write, so one Undo. */
class SeriesEditService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val stored = RemovedLines(planner.db)

    /**
     * Applies [change] to the days [scope] takes, seen from [date]. [onDay] is how that day's time is set when the
     * change came from a drag (by default, as "Edit time" does): its cascade pushes lines on that day only. False if
     * the item is gone, or "this one" finds no line on [date].
     */
    suspend fun change(
        itemId: String,
        date: LocalDate,
        scope: SeriesScope,
        change: SeriesValues,
        onDay: ((PlanningData) -> List<Occurrence>)? = null,
    ): Boolean =
        planner.writer.write { write ->
            val data = week(date)
            val item = data.itemsById[itemId] ?: return@write false
            val line = Entries.of(data, itemId, date)
            val timed = !change.time.isEmpty
            val place = onDay ?: { current: PlanningData -> retime(current, itemId, date, change) }
            if (scope == SeriesScope.THIS_ONE) {
                if (line == null) return@write false
                DayEdits.checkNotMoved(data, itemId, date)
                val placed = if (timed) place(data).onEach { write.writeOccurrence(it) } else emptyList()
                val own = change.withoutTime
                if (!own.isEmpty) {
                    val current = placed.firstOrNull { it.itemId == itemId } ?: line.occurrence
                    write.writeOccurrence(current.copy(values = own.orElse(current.values)))
                }
            } else {
                // a ticked line keeps its time, so nothing is placed for it
                val onDate = timed && line != null && line.isPlanned && line.occurrence.status != OccurrenceStatus.DONE
                if (onDate) place(data).forEach { write.writeOccurrence(it) }
                val rows = SeriesRows(item, stored.schedules(itemId), stored.rows(itemId))
                val from = date.takeIf { scope == SeriesScope.THIS_AND_FOLLOWING }
                write.apply(rows, SeriesEdits.change(rows, change, from, date.takeIf { onDate }, planner.ids::newId))
            }
            true
        }

    /** Gives the series [rule] ("Once" when null): from [date] on, or on every day for [SeriesScope.ALL]. */
    suspend fun setRule(
        itemId: String,
        date: LocalDate,
        scope: SeriesScope,
        rule: Recurrence?,
    ) = planner.writer.write { write ->
        require(scope != SeriesScope.THIS_ONE) { "a repeat cannot be set for one day" }
        val from = date.takeIf { scope == SeriesScope.THIS_AND_FOLLOWING }
        val item = week(date).itemsById[itemId] ?: return@write
        val rows = SeriesRows(item, stored.schedules(itemId), stored.rows(itemId))
        val changed = SeriesEdits.setRule(rows, rule, from, planner.ids::newId)
        val gone = SeriesEdits.dropped(rows.lines, rows.schedules, changed, from)
        write.apply(rows, SeriesRows(item, changed, emptyList()))
        // "Once" takes the place of the deletes made after the day it is set from
        if (rule == null && changed.isNotEmpty()) SeriesCuts(planner).end(write, itemId) { from == null || it > from }
        val ids = gone.mapTo(mutableSetOf()) { it.id }
        write.timeEntries.stopRunning(planner.writer.now()) { it.occurrenceId in ids }
        gone.forEach { write.occurrences.delete(itemId, it.date) }
        if (from != null && rule != null) write.reopenCut(planner, itemId, from)
    }

    /**
     * The start the line of [itemId] on [date] would get from being dragged to [index] in the list; null if the drag
     * only changes the order.
     */
    suspend fun startAfterMove(
        itemId: String,
        date: LocalDate,
        index: Int,
    ): LocalTime? =
        withContext(planner.context) {
            val data = week(date)
            val before = Entries.of(data, itemId, date)?.occurrence?.plannedStart
            Timeline
                .moveTo(data, date, itemId, index)
                .firstOrNull { OccurrenceId.of(it.itemId, it.date) == OccurrenceId.of(itemId, date) }
                ?.plannedStart
                ?.takeIf { it != before }
        }

    private fun week(date: LocalDate): PlanningData {
        val (from, to) = weekOf(date)
        return store.load(from, to)
    }

    private fun retime(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
        change: SeriesValues,
    ): List<Occurrence> {
        val line = requireNotNull(Entries.of(data, itemId, date)).occurrence
        val start = if (change.start != null) change.start.value else line.plannedStart
        val minutes = if (change.minutes != null) change.minutes.value else line.plannedMinutes
        return Timeline.setTimeFrame(data, date, itemId, start, minutes)
    }

    private fun Tx.apply(
        before: SeriesRows,
        after: SeriesRows,
    ) {
        if (after.item != before.item) items.update(after.item.id) { after.item }
        val known = before.schedules.mapTo(mutableSetOf()) { it.id }
        after.schedules.forEach { next ->
            if (next.id in known) schedules.update(next.id) { next } else schedules.create(next)
        }
        after.lines.forEach { writeOccurrence(it) }
    }
}
