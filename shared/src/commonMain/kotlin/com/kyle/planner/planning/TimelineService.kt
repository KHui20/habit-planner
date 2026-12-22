package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.Occurrence
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Time frames on a day: set or clear a start and length, resize, drag-reorder and the per-day cascade toggle. */
class TimelineService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    suspend fun setTimeFrame(
        itemId: String,
        date: LocalDate,
        start: LocalTime?,
        minutes: Int?,
    ): List<Occurrence> = edit(date) { Timeline.setTimeFrame(it, date, itemId, start, minutes) }

    suspend fun resize(
        itemId: String,
        date: LocalDate,
        minutes: Int?,
    ): List<Occurrence> = edit(date) { Timeline.resize(it, date, itemId, minutes) }

    suspend fun moveTo(
        itemId: String,
        date: LocalDate,
        index: Int,
    ): List<Occurrence> = edit(date) { Timeline.moveTo(it, date, itemId, index) }

    suspend fun setCascade(
        date: LocalDate,
        on: Boolean,
    ) {
        planner.writer.write { it.days.setCascade(date, on) }
    }

    /** Runs [rule] on the day's snapshot and writes every occurrence it returns, in one transaction. */
    suspend fun edit(
        date: LocalDate,
        rule: (PlanningData) -> List<Occurrence>,
    ): List<Occurrence> =
        planner.writer.write { write ->
            val (from, to) = weekOf(date)
            rule(store.load(from, to)).onEach { write.writeOccurrence(it) }
        }
}
