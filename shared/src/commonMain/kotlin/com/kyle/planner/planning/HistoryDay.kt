package com.kyle.planner.planning

import kotlinx.datetime.LocalDate

data class HistoryDay(
    val date: LocalDate,
    val state: DayState,
)
