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
    /** What this one day has instead of the series' name, notes, reminder and target (its time is the planned time). */
    val values: SeriesValues = SeriesValues.NONE,
) {
    val id: String get() = OccurrenceId.of(itemId, date)

    /**
     * The user deleted this one day of a repeating item (D69). The row stays, so that the rule puts no new line there,
     * and says it in `moved_to`: its own date, which no move writes. Everything else is as it was, for Restore.
     */
    val removed: Boolean get() = movedTo == date && status != OccurrenceStatus.MOVED
}
