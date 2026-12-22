package com.kyle.planner.planning

import kotlinx.datetime.LocalDate

data class StatsSummary(
    val from: LocalDate,
    val to: LocalDate,
    val completion: Completion,
    val minutesByDay: Map<LocalDate, Long>,
    val minutesByItem: Map<String, Long>,
) {
    val minutes: Long get() = minutesByDay.values.sum()
}
