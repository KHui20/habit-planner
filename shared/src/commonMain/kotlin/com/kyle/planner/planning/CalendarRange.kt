package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Why a line is only shown when asked for ("Show moved", "Show deleted", D25). */
enum class Ghost {
    MOVED,

    /** The item is in the trash. */
    DELETED,

    /** This day of a repeating item was deleted (D69). */
    REMOVED,
}

/** The rows of the items in the trash, as [data] whose items are those, and the day each of them was deleted. */
data class DeletedRows(
    val data: PlanningData,
    val deletedOn: Map<String, LocalDate>,
    /** The days of live items that were deleted and can be restored. */
    val removed: List<PlanEntry> = emptyList(),
    /** Days that have the item again (or nothing of it) but still offer Restore of its stopped repeat (D72). */
    val stopped: List<PlanEntry> = emptyList(),
)

/** One item on a calendar day. */
data class CalendarLine(
    val item: Item,
    val occurrence: Occurrence,
    val ghost: Ghost? = null,
    /** The item has a Repeat setting as seen from this day: a change to its time asks which days (D70). */
    val repeats: Boolean = false,
) {
    val status: OccurrenceStatus get() = occurrence.status
}

/** The dot of a month cell: completion for a past day, load for today and later days. */
enum class DayDot {
    NONE,
    ALL_DONE,
    SOME_DONE,
    NONE_DONE,
    LIGHT,
    MEDIUM,
    HEAVY,
}

/**
 * One day of the calendar: [timed] lines in logical-day order, then the [untimed] ones. Moved-away and deleted lines
 * are apart in [ghosts] and count for nothing (deleted ones only when they were asked for).
 */
data class CalendarDay(
    val date: LocalDate,
    val timed: List<CalendarLine>,
    val untimed: List<CalendarLine>,
    val completion: Completion,
    val dot: DayDot,
    val ghosts: List<CalendarLine> = emptyList(),
) {
    val lines: List<CalendarLine> get() = timed + untimed
}

data class CalendarRange(
    val today: LocalDate,
    val dayStart: LocalTime,
    val days: List<CalendarDay>,
)

/** Builds the month and week views from a [PlanningData] snapshot; recurrences are projected, never stored. */
object CalendarPlanner {
    /** A month grid is six weeks. */
    const val MAX_DAYS = 42

    private const val LIGHT_LOAD = 2
    private const val MEDIUM_LOAD = 5

    fun range(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
        today: LocalDate,
        deleted: DeletedRows? = null,
    ): CalendarRange = CalendarRange(today, data.settings.dayStart, from.datesTo(to).map { day(data, it, today, deleted) })

    private fun day(
        data: PlanningData,
        date: LocalDate,
        today: LocalDate,
        deleted: DeletedRows?,
    ): CalendarDay {
        val dayStart = data.settings.dayStart
        val (entries, moved) = Entries.on(data, date).partition { it.isPlanned }
        val (timed, untimed) = entries.partition { it.start != null }
        val completion = Stats.completionOf(data, entries, today)
        val load = entries.count { it.occurrence.status != OccurrenceStatus.SKIPPED }
        return CalendarDay(
            date,
            timed
                .sortedWith(compareBy({ TimeMath.startMinute(it.occurrence, dayStart) }, { it.sortKey }, { it.item.id }))
                .map { calendarLine(data, it) },
            untimed
                .sortedWith(compareBy({ it.sortKey }, { it.item.id }))
                .map { calendarLine(data, it) },
            completion,
            if (date < today) completionDot(completion) else loadDot(load),
            ghosts(moved, Ghost.MOVED, dayStart) +
                ghosts(deletedOn(deleted, date), Ghost.DELETED, dayStart) +
                ghosts(removedOn(data, deleted, date), Ghost.REMOVED, dayStart),
        )
    }

    /**
     * The lines deleted items had on [date]: the stored ones, and what their rules put on the days up to the one they
     * were deleted on (not on every day after it).
     */
    private fun deletedOn(
        deleted: DeletedRows?,
        date: LocalDate,
    ): List<PlanEntry> {
        if (deleted == null) return emptyList()
        return Entries.on(deleted.data, date).filter { entry ->
            val last = deleted.deletedOn[entry.item.id]
            entry.isPlanned && (entry.stored || (last != null && date <= last))
        }
    }

    private fun calendarLine(
        data: PlanningData,
        entry: PlanEntry,
    ): CalendarLine {
        val repeats = Series.repeatsOn(data.schedulesByItem[entry.item.id].orEmpty(), entry.date)
        return CalendarLine(entry.item, entry.occurrence, repeats = repeats)
    }

    private fun removedOn(
        data: PlanningData,
        deleted: DeletedRows?,
        date: LocalDate,
    ): List<PlanEntry> =
        deleted
            ?.let { it.removed + it.stopped }
            .orEmpty()
            .filter { it.date == date }
            .map { it.copy(item = data.itemOn(it.item, date, it.occurrence)) }

    private fun ghosts(
        entries: List<PlanEntry>,
        kind: Ghost,
        dayStart: LocalTime,
    ): List<CalendarLine> =
        entries
            .sortedWith(compareBy({ TimeMath.startMinute(it.occurrence, dayStart) }, { it.sortKey }, { it.item.id }))
            .map { CalendarLine(it.item, it.occurrence, kind) }

    private fun completionDot(c: Completion): DayDot =
        when {
            c.done == 0 && c.missed == 0 -> DayDot.NONE
            c.missed == 0 -> DayDot.ALL_DONE
            c.done == 0 -> DayDot.NONE_DONE
            else -> DayDot.SOME_DONE
        }

    private fun loadDot(lines: Int): DayDot =
        when {
            lines == 0 -> DayDot.NONE
            lines <= LIGHT_LOAD -> DayDot.LIGHT
            lines <= MEDIUM_LOAD -> DayDot.MEDIUM
            else -> DayDot.HEAVY
        }
}
