package com.kyle.planner.domain

import kotlinx.datetime.LocalTime

/** A line a move pushed on the target day: where it was ([start]) and where it was pushed to. */
data class PushedLine(
    val itemId: String,
    val start: LocalTime,
    val startDayOffset: Int,
    val pushedStart: LocalTime,
    val pushedDayOffset: Int,
    val minutes: Int? = null,
)
