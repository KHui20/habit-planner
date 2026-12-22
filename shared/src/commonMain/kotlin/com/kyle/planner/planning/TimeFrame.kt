package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence
import kotlinx.datetime.LocalTime

/** A start time and length on a day ([startDayOffset] > 0 means the line was pushed past the day's end). */
data class TimeFrame(
    val start: LocalTime?,
    val minutes: Int?,
    val startDayOffset: Int = 0,
) {
    companion object {
        fun of(occurrence: Occurrence): TimeFrame =
            TimeFrame(occurrence.plannedStart, occurrence.plannedMinutes, occurrence.startDayOffset)
    }
}
