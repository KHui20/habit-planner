package com.kyle.planner.planning

/** Times-per-week habit progress: [done] of [target] this week. */
data class Quota(
    val done: Int,
    val target: Int,
) {
    val met: Boolean get() = done >= target
}
