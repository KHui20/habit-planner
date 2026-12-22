package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence
import kotlinx.datetime.LocalTime

/** Logical-minute arithmetic: minutes since the day start, so 02:00-start days run 02:00 to 01:59 next morning. */
object TimeMath {
    const val MINUTES_PER_DAY = 1440
    private const val MINUTES_PER_HOUR = 60

    fun logicalMinute(
        time: LocalTime,
        dayStart: LocalTime,
    ): Int = (minutes(time) - minutes(dayStart)).mod(MINUTES_PER_DAY)

    fun timeAt(
        logicalMinute: Int,
        dayStart: LocalTime,
    ): LocalTime {
        val m = (minutes(dayStart) + logicalMinute).mod(MINUTES_PER_DAY)
        return LocalTime(m / MINUTES_PER_HOUR, m % MINUTES_PER_HOUR)
    }

    fun startMinute(
        occurrence: Occurrence,
        dayStart: LocalTime,
    ): Int? = occurrence.plannedStart?.let { logicalMinute(it, dayStart) + occurrence.startDayOffset * MINUTES_PER_DAY }

    fun withStartMinute(
        occurrence: Occurrence,
        minute: Int,
        dayStart: LocalTime,
    ): Occurrence = occurrence.copy(plannedStart = timeAt(minute, dayStart), startDayOffset = minute.floorDiv(MINUTES_PER_DAY))

    private fun minutes(time: LocalTime): Int = time.hour * MINUTES_PER_HOUR + time.minute
}
