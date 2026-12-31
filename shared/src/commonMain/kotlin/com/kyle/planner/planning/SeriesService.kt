package com.kyle.planner.planning

import com.kyle.planner.data.CutSchedule
import com.kyle.planner.data.Planner
import com.kyle.planner.data.REMOVED_FIELD
import com.kyle.planner.data.RemovedMark
import com.kyle.planner.data.Tx
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * Deleting days of a repeating item, and Restore of them (D69). "All in series" is the ordinary item delete. Each
 * call is one write, so one Undo. A running timer on a deleted line stops; logged time stays.
 */
class SeriesService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    private val removed = RemovedLines(planner.db)
    private val cuts = SeriesCuts(planner)

    /** "This one": takes the line of [date] away. False if the item has none there. */
    suspend fun removeOne(
        itemId: String,
        date: LocalDate,
    ): Boolean =
        planner.writer.write { write ->
            val (from, to) = weekOf(date)
            val data = store.load(from, to)
            DayEdits.checkNotMoved(data, itemId, date)
            val entry = Entries.of(data, itemId, date) ?: return@write false
            write.stopTimers(itemId) { it == date }
            write.hide(entry.occurrence, RemovedMark(virtual = !entry.stored))
            true
        }

    /** The repeat rule of the series as seen from [date]; null if the item has none. */
    suspend fun ruleOn(
        itemId: String,
        date: LocalDate,
    ): Recurrence? =
        withContext(planner.context) {
            val reaching = removed.schedules(itemId).filter { Series.repeatsOn(listOf(it), date) }
            (reaching.firstOrNull { it.startDate <= date } ?: reaching.minByOrNull { it.startDate })?.rule
        }

    /** How many ticked days "this and following" from [date] takes away. */
    suspend fun tickedFrom(
        itemId: String,
        date: LocalDate,
    ): Int =
        withContext(planner.context) {
            removed.rows(itemId).count { it.date >= date && !it.removed && it.status == OccurrenceStatus.DONE }
        }

    /**
     * "This and following": ends the series the day before [date] and takes away every line from [date] on, ticked
     * ones included. A "Moved to" line stays as it is. False if there is nothing to take away.
     */
    suspend fun removeFollowing(
        itemId: String,
        date: LocalDate,
    ): Boolean =
        planner.writer.write { write ->
            val (from, to) = weekOf(date)
            val data = store.load(from, to)
            DayEdits.checkNotMoved(data, itemId, date)
            val item: Item = requireNotNull(data.itemsById[itemId]) { "no live item $itemId" }
            val rows = removed.rows(itemId).filter { it.date >= date }
            val lines = rows.filter { !it.removed && it.status != OccurrenceStatus.MOVED }
            val schedules = removed.schedules(itemId)
            val ended = Series.endBefore(schedules, date)
            if (ended.isEmpty() && lines.isEmpty()) return@write false

            write.stopTimers(itemId) { it >= date }
            val cut =
                ended.map { next ->
                    write.schedules.update(next.id) { next }
                    CutSchedule(next.id, schedules.first { it.id == next.id }.endDate, next.deleted)
                }
            // the day it was chosen on holds the record for Restore, whether or not there was a line on it
            val onDay = rows.firstOrNull { it.date == date }
            val virtual = onDay == null || (onDay.removed && removed.mark(onDay.id)?.virtual == true)
            write.hide(onDay ?: Entries.virtual(data, item, date), RemovedMark(virtual, date, cut))
            lines.filter { it.date != date }.forEach { write.hide(it, RemovedMark(virtual = false, from = date)) }
            true
        }

    /**
     * Restore of the line deleted from [date]; after "this and following" from that day, the series with all the days
     * that went with it, unless another repeat has been set since. False if there is nothing to restore (any more).
     */
    suspend fun restore(
        itemId: String,
        date: LocalDate,
    ): Boolean =
        planner.writer.write { write ->
            val rows = removed.rows(itemId)
            val line = rows.firstOrNull { it.date == date } ?: return@write false
            val mark = removed.restorable(line, planner.writer.now().toEpochMilliseconds()) ?: return@write false
            val series = mark.from == date && cuts.stillCut(line, mark)
            if (series) mark.schedules.forEach { cuts.resume(write, itemId, it, date) }
            val back = if (series) rows.filter { it.removed && removed.mark(it.id)?.from == date } else listOf(line)
            val (from, to) = windowOf(back.minOf { it.date }, back.maxOf { it.date })
            // read again: the rules are back
            val data = store.load(from, to)
            back.forEach {
                // a day that had no stored line has none again, so that it follows the item as before
                if (removed.mark(it.id)?.virtual == true && Entries.scheduleOn(data, itemId, it.date) != null) {
                    write.occurrences.delete(itemId, it.date)
                } else {
                    // no period covers it: it keeps what it was called and so on itself
                    val covered = data.periodOn(itemId, it.date) != null
                    val values = if (covered) it.values else it.values.orElse(removed.valuesAt(itemId, it.date))
                    write.writeOccurrence(it.copy(movedTo = null, values = values))
                }
            }
            true
        }

    private fun Tx.hide(
        line: Occurrence,
        mark: RemovedMark,
    ) {
        writeOccurrence(line.copy(movedTo = line.date))
        occurrences.mark(line.id, REMOVED_FIELD, mark.encode())
    }

    private fun Tx.stopTimers(
        itemId: String,
        on: (LocalDate) -> Boolean,
    ) {
        timeEntries.stopRunning(planner.writer.now()) { entry ->
            val line = OccurrenceId.parseOrNull(entry.occurrenceId)
            line != null && line.first == itemId && on(line.second)
        }
    }
}

/**
 * A repeat set from [from] on. The days "this and following" took without a line of their own are free again for the
 * new rule; an open line comes back as it was; a ticked or skipped one stays deleted.
 */
internal fun Tx.reopenCut(
    planner: Planner,
    itemId: String,
    from: LocalDate,
) {
    val removed = RemovedLines(planner.db)
    removed.rows(itemId).filter { it.date >= from && it.removed }.forEach { line ->
        val mark = removed.mark(line.id)
        when {
            mark?.from == null -> Unit
            mark.virtual -> occurrences.delete(itemId, line.date)
            line.status == OccurrenceStatus.OPEN -> writeOccurrence(line.copy(movedTo = null))
        }
    }
}
