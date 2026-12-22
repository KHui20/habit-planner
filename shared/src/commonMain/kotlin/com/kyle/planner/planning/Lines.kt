package com.kyle.planner.planning

import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.PushedLine
import kotlinx.datetime.LocalDate

/** Builds occurrence rows for copies and additions. */
object Lines {
    fun create(
        itemId: String,
        date: LocalDate,
        frame: TimeFrame,
        sortKey: String,
    ): Occurrence =
        Occurrence(
            itemId = itemId,
            date = date,
            plannedStart = frame.start,
            plannedMinutes = frame.minutes,
            startDayOffset = if (frame.start == null) 0 else frame.startDayOffset,
            sortKey = sortKey,
        )

    /** A fresh, unticked copy of [occurrence] on [date] (A16: status and completion are not copied). */
    fun copyTo(
        occurrence: Occurrence,
        date: LocalDate,
    ): Occurrence = create(occurrence.itemId, date, TimeFrame.of(occurrence), occurrence.sortKey)

    /** The lines [placement] pushed, as `occurrence.pushed` entries (where each was and where it went). */
    fun pushedBy(
        data: PlanningData,
        placement: Placement,
    ): List<PushedLine> =
        placement.shifted.mapNotNull { after ->
            val before = Entries.of(data, after.itemId, after.date)?.occurrence
            val from = before?.plannedStart
            val to = after.plannedStart
            if (from != null && to != null) {
                PushedLine(after.itemId, from, before.startDayOffset, to, after.startDayOffset, after.plannedMinutes)
            } else {
                null
            }
        }
}
