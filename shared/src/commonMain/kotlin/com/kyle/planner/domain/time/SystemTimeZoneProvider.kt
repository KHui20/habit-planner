package com.kyle.planner.domain.time

import kotlinx.datetime.TimeZone

object SystemTimeZoneProvider : TimeZoneProvider {
    override fun current(): TimeZone = TimeZone.currentSystemDefault()
}
