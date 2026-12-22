package com.kyle.planner.planning

import kotlin.time.Duration
import kotlin.time.Instant

/** Timer for one line: [closed] is finished time, [total] adds the running entry as of when this state was built. */
data class TimerState(
    val runningEntryId: String?,
    val runningSince: Instant?,
    val total: Duration,
    val closed: Duration = total,
) {
    val running: Boolean get() = runningEntryId != null

    /** Total at [now]: closed entries plus the running one. */
    fun totalAt(now: Instant): Duration = runningSince?.let { closed + (now - it).coerceAtLeast(Duration.ZERO) } ?: total
}
