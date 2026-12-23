package com.kyle.planner.ui

import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.CalendarRange
import com.kyle.planner.planning.TimeMath
import com.kyle.planner.ui.model.CalendarGrid
import com.kyle.planner.ui.model.Lane

/** A timed line in column [day], [start] in logical minutes; [minutes] is its stored length (0 for none). */
internal data class Block(
    val day: Int,
    val line: CalendarLine,
    val start: Int,
    val minutes: Int,
    val lane: Lane,
) {
    /** A block is drawn at least a slot long, so that it is big enough to hit. */
    val shown: Int get() = maxOf(minutes, CalendarGrid.SLOT)

    val date get() = line.occurrence.date
    val id get() = line.item.id
}

/** Where the timed lines of a week go. */
internal class WeekModel(
    val range: CalendarRange,
) {
    val blocks: List<Block> =
        range.days.flatMapIndexed { index, day ->
            val starts = day.timed.map { TimeMath.startMinute(it.occurrence, range.dayStart) ?: 0 }
            val lengths = day.timed.map { it.occurrence.plannedMinutes ?: 0 }
            val lanes = CalendarGrid.lanes(starts.indices.map { starts[it] to starts[it] + maxOf(lengths[it], CalendarGrid.SLOT) })
            day.timed.indices.map { Block(index, day.timed[it], starts[it], lengths[it], lanes[it]) }
        }

    /** The lanes side by side in each column. */
    val lanes: List<Int> = range.days.indices.map { d -> blocks.filter { it.day == d }.maxOfOrNull { it.lane.lanes } ?: 1 }

    /** The grid ends at the end of the day, or later when lines were pushed past it ("+1 day"). */
    val hours: Int =
        blocks
            .maxOfOrNull { (it.start + it.shown + MINUTES_PER_HOUR - 1) / MINUTES_PER_HOUR }
            ?.coerceAtLeast(HOURS_PER_DAY) ?: HOURS_PER_DAY

    companion object {
        const val MINUTES_PER_HOUR = 60
        private const val HOURS_PER_DAY = 24
    }
}
