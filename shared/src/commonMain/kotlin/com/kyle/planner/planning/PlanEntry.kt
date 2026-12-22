package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** An item on a day: its stored (or virtual, [stored] = false) occurrence and the schedule that put it there. */
data class PlanEntry(
    val item: Item,
    val occurrence: Occurrence,
    val stored: Boolean,
    val schedule: Schedule?,
) {
    val date: LocalDate get() = occurrence.date
    val quotaTarget: Int? get() = (schedule?.rule as? Recurrence.TimesPerWeek)?.n
    val start: LocalTime? get() = occurrence.plannedStart
    val minutes: Int? get() = occurrence.plannedMinutes
    val sortKey: String get() = occurrence.sortKey.ifEmpty { item.sortKey }

    /** False for a MOVED line: it is never a free slot and takes no part in placement. */
    val isPlanned: Boolean get() = occurrence.status != OccurrenceStatus.MOVED
}
