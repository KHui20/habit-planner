package com.kyle.planner.planning

/** A timed line on a logical day: [start] minutes after the day start, [minutes] long. */
data class Slot(
    val id: String,
    val start: Int,
    val minutes: Int,
) {
    val end: Int get() = start + minutes
}
