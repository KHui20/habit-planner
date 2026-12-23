package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** One item on a calendar day. */
data class CalendarLine(
    val item: Item,
    val occurrence: Occurrence,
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

/** One day of the calendar: [timed] lines in logical-day order, then the [untimed] ones; moved-away lines are left out. */
data class CalendarDay(
    val date: LocalDate,
    val timed: List<CalendarLine>,
    val untimed: List<CalendarLine>,
    val completion: Completion,
    val dot: DayDot,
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
    ): CalendarRange = CalendarRange(today, data.settings.dayStart, from.datesTo(to).map { day(data, it, today) })

    private fun day(
        data: PlanningData,
        date: LocalDate,
        today: LocalDate,
    ): CalendarDay {
        val dayStart = data.settings.dayStart
        val entries = Entries.on(data, date).filter { it.isPlanned }
        val (timed, untimed) = entries.partition { it.start != null }
        val completion = Stats.completionOf(data, entries, today)
        val load = entries.count { it.occurrence.status != OccurrenceStatus.SKIPPED }
        return CalendarDay(
            date,
            timed
                .sortedWith(compareBy({ TimeMath.startMinute(it.occurrence, dayStart) }, { it.sortKey }, { it.item.id }))
                .map { CalendarLine(it.item, it.occurrence) },
            untimed
                .sortedWith(compareBy({ it.sortKey }, { it.item.id }))
                .map { CalendarLine(it.item, it.occurrence) },
            completion,
            if (date < today) completionDot(completion) else loadDot(load),
        )
    }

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
