package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence

/** Result of [Timeline.place]: the requested lines with their final starts, plus existing lines it pushed. */
data class Placement(
    val created: List<Occurrence>,
    val shifted: List<Occurrence>,
)
