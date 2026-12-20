package com.kyle.planner.domain.time

import com.kyle.planner.domain.Settings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

class DayClock(
    private val clock: Clock,
    private val zones: TimeZoneProvider,
) {
    fun now(): Instant = clock.now()

    fun zone(settings: Settings): TimeZone = settings.zone(zones.current())

    fun today(settings: Settings): LocalDate = LogicalDay.of(now(), zone(settings), settings.dayStart)

    fun rangeOf(
        date: LocalDate,
        settings: Settings,
    ): InstantRange = LogicalDay.rangeOf(date, zone(settings), settings.dayStart)
}
