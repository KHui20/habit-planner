package com.kyle.planner.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

data class Occurrence(
    val itemId: String,
    val date: LocalDate,
    val status: OccurrenceStatus = OccurrenceStatus.OPEN,
    val movedTo: LocalDate? = null,
    val plannedStart: LocalTime? = null,
    val plannedMinutes: Int? = null,
    val startDayOffset: Int = 0,
    val sortKey: String = "",
    val completedAt: Instant? = null,
    /** Lines this move's placement pushed on the target day (kept on the MOVED line for Undo move). */
    val pushed: List<PushedLine> = emptyList(),
    val deleted: Boolean = false,
) {
    val id: String get() = OccurrenceId.of(itemId, date)
}
