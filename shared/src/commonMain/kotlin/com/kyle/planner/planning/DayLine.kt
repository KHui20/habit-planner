package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalTime

/** One row on a day (Today / day view): the item, its occurrence (stored or virtual) and display extras. */
data class DayLine(
    val item: Item,
    val occurrence: Occurrence,
    val isVirtual: Boolean,
    val missed: Boolean,
    val breadcrumb: List<Crumb>,
    val progress: Progress?,
    val timer: TimerState,
    val quota: Quota?,
    /** The item has a Repeat setting as seen from this day: deleting asks which days (D69). */
    val repeats: Boolean = false,
) {
    val status: OccurrenceStatus get() = occurrence.status
    val start: LocalTime? get() = occurrence.plannedStart
    val minutes: Int? get() = occurrence.plannedMinutes
    val startDayOffset: Int get() = occurrence.startDayOffset
    val readOnly: Boolean get() = occurrence.status == OccurrenceStatus.MOVED
    val sortKey: String get() = occurrence.sortKey.ifEmpty { item.sortKey }
}
