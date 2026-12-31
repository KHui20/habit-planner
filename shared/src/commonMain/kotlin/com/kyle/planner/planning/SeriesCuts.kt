package com.kyle.planner.planning

import com.kyle.planner.data.CutSchedule
import com.kyle.planner.data.Planner
import com.kyle.planner.data.REMOVED_FIELD
import com.kyle.planner.data.RemovedMark
import com.kyle.planner.data.Tx
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** A schedule that "this and following" ended: still so, ended earlier still by a delete made later, or changed. */
private enum class Standing {
    AS_LEFT,
    CUT_AGAIN,
    CHANGED,
}

/**
 * The schedules "this and following" ended (D69), for Restore. Several such deletes of one series can be restored in
 * any order: each gives back its own days and leaves the days of the others deleted.
 */
internal class SeriesCuts(
    private val planner: Planner,
) {
    private val removed = RemovedLines(planner.db)

    /**
     * Whether the series is still as "this and following" from [line] left it, or was only cut further by such a delete
     * made later: a repeat set since takes its place. Restore brings the series back over the days [mark] took it from,
     * which a repeat set since must not reach.
     */
    fun stillCut(
        line: Occurrence,
        mark: RemovedMark,
    ): Boolean {
        val ids = mark.schedules.mapTo(mutableSetOf()) { it.id }
        val others = removed.schedules(line.itemId).filter { it.id !in ids }
        val taken =
            mark.schedules.map { cut ->
                val row = removed.schedule(cut.id)?.takeIf { standing(line.itemId, cut, line.date) != Standing.CHANGED } ?: return false
                maxOf(line.date, row.startDate) to (if (cut.deleted) row.endDate else cut.end)
            }
        return taken.ifEmpty { listOf(line.date to null) }.none { (start, end) ->
            others.any { other -> (end == null || other.startDate <= end) && other.endDate.let { it == null || it >= start } }
        }
    }

    /**
     * Gives the schedule of [cut] its days from [from] back. If a later "this and following" has ended it earlier
     * still, those days stay deleted and a schedule of their own brings these back; a delete made before for days
     * further on then belongs to the new one.
     */
    fun resume(
        write: Tx,
        itemId: String,
        cut: CutSchedule,
        from: LocalDate,
    ) {
        if (standing(itemId, cut, from) == Standing.AS_LEFT) {
            write.schedules.update(cut.id) { if (cut.deleted) it.copy(deleted = false) else it.copy(endDate = cut.end) }
            return
        }
        val row = requireNotNull(removed.schedule(cut.id))
        val rest = row.copy(id = planner.ids.newId(), startDate = maxOf(from, row.startDate), endDate = cut.end, deleted = false)
        write.schedules.create(rest)
        following(itemId).filter { (day, mark) -> day > from && mark.schedules.any { it.id == cut.id } }.forEach { (day, mark) ->
            val repointed = mark.schedules.map { if (it.id == cut.id) it.copy(id = rest.id) else it }
            write.occurrences.mark(OccurrenceId.of(itemId, day), REMOVED_FIELD, mark.copy(schedules = repointed).encode())
        }
    }

    /** How the schedule of [cut] stands against the delete from [from]. */
    private fun standing(
        itemId: String,
        cut: CutSchedule,
        from: LocalDate,
    ): Standing {
        val row = removed.schedule(cut.id)
        val last = from.minus(1, DateTimeUnit.DAY)
        return when {
            row == null -> Standing.CHANGED
            row.deleted == cut.deleted && (cut.deleted || row.endDate == last) -> Standing.AS_LEFT
            cut.deleted -> Standing.CHANGED
            cutAfter(itemId, cut.id, from) -> Standing.CUT_AGAIN
            else -> Standing.CHANGED
        }
    }

    /** Whether a delete from an earlier day ended the schedule where the delete from [from] had left it. */
    private fun cutAfter(
        itemId: String,
        scheduleId: String,
        from: LocalDate,
    ): Boolean {
        val last = from.minus(1, DateTimeUnit.DAY)
        return following(itemId).any { (day, mark) ->
            day < from && mark.schedules.any { it.id == scheduleId && it.end == last && standing(itemId, it, day) != Standing.CHANGED }
        }
    }

    /** The "this and following" deletes of the item that are not restored: the day of each and its mark. */
    private fun following(itemId: String): List<Pair<LocalDate, RemovedMark>> =
        removed
            .rows(itemId)
            .filter { it.removed }
            .mapNotNull { row -> removed.mark(row.id)?.takeIf { it.from == row.date }?.let { row.date to it } }
}
