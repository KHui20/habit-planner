package com.kyle.planner.domain

import kotlin.time.Duration
import kotlin.time.Instant

data class TimeEntry(
    val id: String,
    val occurrenceId: String,
    val startedAt: Instant,
    val endedAt: Instant? = null,
    val manual: Boolean = false,
    val deleted: Boolean = false,
) {
    val running: Boolean get() = endedAt == null

    fun duration(now: Instant): Duration = ((endedAt ?: now) - startedAt).coerceAtLeast(Duration.ZERO)

    fun validationError(): String? = if (endedAt != null && endedAt < startedAt) "endedAt $endedAt is before startedAt $startedAt" else null
}
