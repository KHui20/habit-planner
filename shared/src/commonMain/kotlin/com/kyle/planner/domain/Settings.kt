package com.kyle.planner.domain

import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

data class Settings(
    val dayStart: LocalTime = LocalTime(0, 0),
    val cascadeDefault: Boolean = true,
    /** Synced time-zone override; null (or unknown) means the device zone. */
    val timeZoneId: String? = null,
) {
    fun zone(device: TimeZone): TimeZone = timeZoneId?.takeIf { isKnownZone(it) }?.let { TimeZone.of(it) } ?: device

    fun validationError(): String? = if (timeZoneId != null && !isKnownZone(timeZoneId)) "unknown time zone '$timeZoneId'" else null

    companion object {
        fun isKnownZone(id: String): Boolean = id in TimeZone.availableZoneIds
    }
}
