package com.kyle.planner.domain.time

import kotlinx.datetime.TimeZone

fun interface TimeZoneProvider {
    fun current(): TimeZone
}
