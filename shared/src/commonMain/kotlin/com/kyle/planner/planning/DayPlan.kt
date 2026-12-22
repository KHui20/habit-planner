package com.kyle.planner.planning

import kotlinx.datetime.LocalDate

data class DayPlan(
    val date: LocalDate,
    val today: LocalDate,
    val cascadeTimes: Boolean,
    val timed: List<DayLine>,
    val untimed: List<DayLine>,
    val missed: List<DayLine>,
) {
    val lines: List<DayLine> get() = timed + untimed

    val isEmpty: Boolean get() = timed.isEmpty() && untimed.isEmpty() && missed.isEmpty()
}
