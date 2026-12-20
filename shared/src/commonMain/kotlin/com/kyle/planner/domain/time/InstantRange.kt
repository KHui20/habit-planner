package com.kyle.planner.domain.time

import kotlin.time.Instant

data class InstantRange(
    val start: Instant,
    val endExclusive: Instant,
) {
    operator fun contains(instant: Instant): Boolean = instant >= start && instant < endExclusive
}
