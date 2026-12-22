package com.kyle.planner.planning

import com.kyle.planner.domain.OccurrenceId
import kotlinx.datetime.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Logged minutes, summed from `time_entry` and never stored. An entry belongs to the day (and item) of the
 * occurrence it was logged on (PD-4: attribution follows the occurrence id, not the clock time of the entry).
 */
object TimeStats {
    /** Whole minutes per day for every day from [from] to [to] (zero for days with nothing logged). */
    fun minutesByDay(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
        now: Instant,
    ): Map<LocalDate, Long> {
        val byDay =
            data.timeEntries
                .mapNotNull { e -> data.dateOf(e)?.takeIf { it in from..to }?.let { it to e.duration(now) } }
                .groupBy({ it.first }, { it.second })
        return from.datesTo(to).associateWith { day -> sum(byDay[day] ?: emptyList()).inWholeMinutes }
    }

    /** Whole minutes per item over [from]..[to]. */
    fun minutesByItem(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
        now: Instant,
    ): Map<String, Long> =
        data.timeEntries
            .filter { e -> data.dateOf(e)?.let { it in from..to } ?: false }
            .groupBy { OccurrenceId.parse(it.occurrenceId).first }
            .mapValues { (_, entries) -> sum(entries.map { it.duration(now) }).inWholeMinutes }

    private fun sum(list: List<Duration>): Duration = list.fold(Duration.ZERO) { a, b -> a + b }
}
