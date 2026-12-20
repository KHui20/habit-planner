package com.kyle.planner.domain.time

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * The only source of "today" (D14): a day runs from [dayStart] on its date to [dayStart] on the next.
 * A day start inside a DST gap is shifted forward by the gap (PD-12), which is how [toInstant] resolves gaps.
 */
object LogicalDay {
    fun of(
        instant: Instant,
        zone: TimeZone,
        dayStart: LocalTime,
    ): LocalDate {
        val date = instant.toLocalDateTime(zone).date
        return if (instant >= startOf(date, zone, dayStart)) date else date.minus(1, DateTimeUnit.DAY)
    }

    fun startOf(
        date: LocalDate,
        zone: TimeZone,
        dayStart: LocalTime,
    ): Instant = date.atTime(dayStart).toInstant(zone)

    fun rangeOf(
        date: LocalDate,
        zone: TimeZone,
        dayStart: LocalTime,
    ): InstantRange = InstantRange(startOf(date, zone, dayStart), startOf(date.plus(1, DateTimeUnit.DAY), zone, dayStart))
}
