package com.kyle.planner.ui.model

import com.kyle.planner.planning.TimeMath
import com.kyle.planner.planning.isoWeekStart
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.math.floor
import kotlin.math.roundToInt

/** A block's place among the blocks it overlaps: lane [lane] of [lanes]. */
data class Lane(
    val lane: Int,
    val lanes: Int,
)

/**
 * The arithmetic of the calendar views, in logical minutes (minutes since the day start, D14). Times snap to quarter
 * hours of the clock.
 */
object CalendarGrid {
    const val SNAP = 15

    /** The length of a block created by a tap, and the shortest a block is drawn. */
    const val SLOT = 30

    const val MONTH_WEEKS = 6

    /** First and last day of the six-week month grid around [date], Monday first (D5). */
    fun monthRange(date: LocalDate): Pair<LocalDate, LocalDate> {
        val from = LocalDate(date.year, date.month, 1).isoWeekStart()
        return from to from.plus(MONTH_WEEKS * WEEK - 1, DateTimeUnit.DAY)
    }

    private const val WEEK = 7

    private fun dayStartMinute(dayStart: LocalTime): Int = dayStart.hour * MINUTES_PER_HOUR + dayStart.minute

    private const val MINUTES_PER_HOUR = 60

    /** The slot boundary at or before [minute]. */
    private fun floorTo(
        minute: Float,
        step: Int,
        dayStart: LocalTime,
    ): Int {
        val offset = dayStartMinute(dayStart)
        return floor((minute + offset) / step).toInt() * step - offset
    }

    private fun nearest(
        minute: Float,
        dayStart: LocalTime,
    ): Int = floorTo(minute + SNAP / 2f, SNAP, dayStart)

    /** A tap or long press at [minute]: the half hour it is in. */
    fun tapSlot(
        minute: Float,
        dayStart: LocalTime,
    ): Pair<Int, Int> = floorTo(minute, SLOT, dayStart).coerceIn(0, TimeMath.MINUTES_PER_DAY - SLOT) to SLOT

    /** (start, length) of a drag across empty grid from [from] to [to], either direction. */
    fun dragSlot(
        from: Float,
        to: Float,
        dayStart: LocalTime,
    ): Pair<Int, Int> {
        // half a minute of slack, so that a drag ending on a boundary does not take the next quarter
        val start = floorTo(minOf(from, to) + SLACK, SNAP, dayStart).coerceIn(0, TimeMath.MINUTES_PER_DAY - SNAP)
        val down = floorTo(maxOf(from, to) - SLACK, SNAP, dayStart) + SNAP
        return start to (down.coerceAtMost(TimeMath.MINUTES_PER_DAY) - start).coerceAtLeast(SNAP)
    }

    private const val SLACK = 0.5f

    /**
     * The new start of a block dragged by [delta] minutes; less than half a step leaves it as it is. A start is
     * set within the logical day, but dragging down never makes it earlier: a "+1 day" block stays where it is.
     * It also stays while a drag up has not reached the day, as no time past the day's end can be set.
     */
    fun movedStart(
        start: Int,
        delta: Float,
        dayStart: LocalTime,
    ): Int {
        if ((delta / SNAP).roundToInt() == 0) return start
        val aimed = nearest(start + delta, dayStart)
        if (minOf(start, aimed) >= TimeMath.MINUTES_PER_DAY) return start
        val moved = aimed.coerceIn(0, TimeMath.MINUTES_PER_DAY - SNAP)
        return if (delta > 0) maxOf(moved, start) else moved
    }

    /** The new length of a block starting at [start] whose bottom edge was dragged by [delta] minutes. */
    fun resized(
        start: Int,
        minutes: Int,
        delta: Float,
        dayStart: LocalTime,
    ): Int =
        if ((delta / SNAP).roundToInt() == 0) {
            minutes
        } else {
            (nearest(start + minutes + delta, dayStart) - start).coerceIn(SNAP, TimeMath.MINUTES_PER_DAY)
        }

    /**
     * Side-by-side lanes for blocks given as (start, end): blocks that overlap, directly or through others, share the
     * width. The result is in the order of [blocks].
     */
    fun lanes(blocks: List<Pair<Int, Int>>): List<Lane> {
        val order = blocks.indices.sortedWith(compareBy({ blocks[it].first }, { blocks[it].second }))
        val lane = IntArray(blocks.size)
        val count = IntArray(blocks.size)
        val cluster = mutableListOf<Int>()
        val ends = mutableListOf<Int>()

        fun close() {
            cluster.forEach { count[it] = ends.size }
            cluster.clear()
            ends.clear()
        }
        for (i in order) {
            val (start, end) = blocks[i]
            if (ends.isNotEmpty() && ends.all { it <= start }) close()
            val free = ends.indexOfFirst { it <= start }
            if (free < 0) {
                lane[i] = ends.size
                ends.add(end)
            } else {
                lane[i] = free
                ends[free] = end
            }
            cluster.add(i)
        }
        close()
        return blocks.indices.map { Lane(lane[it], count[it]) }
    }
}
