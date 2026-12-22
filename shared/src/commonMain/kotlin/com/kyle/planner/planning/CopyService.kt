package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.domain.Occurrence
import kotlinx.datetime.LocalDate

/** Copy item / day / week: unticked copies (the time frame is kept) placed through [Timeline.place] (behaviour-rules section 6). */
class CopyService(
    private val planner: Planner,
    private val store: PlanningStore,
) {
    /** Copies one item from [from] to [to]; false if nothing was copied (already there, or not on [from]). */
    suspend fun copyOccurrence(
        itemId: String,
        from: LocalDate,
        to: LocalDate,
    ): Boolean = create(from, to) { DayEdits.copies(it, from, to, itemId) }.isNotEmpty()

    suspend fun copyDay(
        from: LocalDate,
        to: LocalDate,
    ): List<Occurrence> = create(from, to) { DayEdits.copies(it, from, to) }

    suspend fun copyWeek(
        fromWeek: LocalDate,
        toWeek: LocalDate,
    ): List<Occurrence> = create(fromWeek, toWeek) { DayEdits.weekCopies(it, fromWeek, toWeek) }

    /** Loads the window spanning [a] and [b], builds the copies with [rule], and places each date's copies. */
    suspend fun create(
        a: LocalDate,
        b: LocalDate,
        rule: (PlanningData) -> List<Occurrence>,
    ): List<Occurrence> =
        planner.writer.write { write ->
            val (from, to) = windowOf(a, b)
            val data = store.load(from, to)
            rule(data).groupBy { it.date }.flatMap { (date, copies) -> write.createPlaced(data, date, copies).created }
        }
}
