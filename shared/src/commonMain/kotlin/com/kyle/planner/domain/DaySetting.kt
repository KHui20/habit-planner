package com.kyle.planner.domain

import kotlinx.datetime.LocalDate

data class DaySetting(
    val date: LocalDate,
    val cascadeTimes: Boolean,
)
