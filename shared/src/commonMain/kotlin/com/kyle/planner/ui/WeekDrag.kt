package com.kyle.planner.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.TimeMath
import com.kyle.planner.ui.model.CalendarGrid
import kotlin.math.abs

/** What a drag picked up. */
internal sealed interface DragSource {
    val day: Int

    /** Empty grid: the drag draws a new item. */
    data class Empty(
        override val day: Int,
    ) : DragSource

    data class Move(
        val block: Block,
    ) : DragSource {
        override val day get() = block.day
    }

    /** The bottom edge of a block. */
    data class Resize(
        val block: Block,
    ) : DragSource {
        override val day get() = block.day
    }

    /** A line without a time, from the all-day row. */
    data class AllDay(
        override val day: Int,
        val line: CalendarLine,
    ) : DragSource
}

/** Where it would land: column [day], at [start] logical minutes (null for the all-day row) for [minutes]. */
internal data class DragTarget(
    val day: Int,
    val start: Int?,
    val minutes: Int,
)

/** Sizes of the grid in pixels, set by each composition. */
internal class GridMetrics(
    val model: WeekModel,
    val minutePx: Float,
    val lefts: List<Float>,
    val widths: List<Float>,
    val resizePx: Float,
    val edgePx: Float,
) {
    fun column(x: Float): Int = lefts.indexOfLast { x >= it }.coerceIn(0, lefts.lastIndex)

    /** The block at [at] (grid pixels), and whether [at] is on its bottom edge. */
    fun hit(at: Offset): Pair<Block, Boolean>? {
        val day = column(at.x)
        for (block in model.blocks.filter { it.day == day }) {
            val width = widths[day] / block.lane.lanes
            val left = lefts[day] + block.lane.lane * width
            val area = Rect(Offset(left, block.start * minutePx), Size(width, block.shown * minutePx))
            if (area.contains(at)) return block to (at.y >= area.bottom - minOf(resizePx, area.height / RESIZE_SHARE))
        }
        return null
    }

    private companion object {
        /** The bottom edge is never more than this share of a block, so that the rest still moves it. */
        const val RESIZE_SHARE = 3
    }
}

/** The one drag of the week view: it turns window positions into a [DragTarget] and reports the drop. */
internal class WeekDrag {
    var source by mutableStateOf<DragSource?>(null)
        private set
    var target by mutableStateOf<DragTarget?>(null)
        private set

    /** Which way to scroll, -1, 0 or 1 each, while the drag is held near an edge. */
    var scroll by mutableStateOf(0 to 0)
        private set

    /** The grid content, and its visible part. */
    var grid: LayoutCoordinates? = null
    var viewport: LayoutCoordinates? = null
    lateinit var metrics: GridMetrics
    var onDrop: (DragSource, DragTarget) -> Unit = { _, _ -> }

    private var origin = Offset.Zero
    private var originInGrid = Offset.Zero
    private var pointer = Offset.Zero

    /** A listener for a node whose drags pick up what [pick] finds at a grid position. */
    fun listener(pick: (Offset) -> DragSource?): DragListener =
        object : DragListener {
            override fun start(at: Offset): Boolean {
                val content = grid?.takeIf { it.isAttached }?.windowToLocal(at)
                val picked = content?.let(pick) ?: return false
                source = picked
                origin = at
                originInGrid = content
                pointer = at
                update()
                return true
            }

            override fun move(at: Offset) {
                pointer = at
                update()
                scroll = direction()
            }

            override fun drop() {
                update()
                val from = source
                val to = target
                end()
                if (from != null && to != null) onDrop(from, to)
            }

            override fun cancel() = end()
        }

    private fun end() {
        source = null
        target = null
        scroll = 0 to 0
    }

    /** Works out the target again (also after the grid scrolled under a finger that did not move). */
    fun update() {
        val picked = source ?: return
        val content = grid?.takeIf { it.isAttached }?.windowToLocal(pointer) ?: return
        target = resolve(picked, content)
    }

    private fun overAllDay(): Boolean {
        val top = viewport?.takeIf { it.isAttached }?.boundsInWindow()?.top ?: return false
        return pointer.y < top
    }

    private fun resolve(
        picked: DragSource,
        content: Offset,
    ): DragTarget {
        val dayStart = metrics.model.range.dayStart
        val minute = content.y / metrics.minutePx
        val delta = (content.y - originInGrid.y) / metrics.minutePx
        val column = metrics.column(content.x)
        return when (picked) {
            is DragSource.Empty -> {
                val from = originInGrid.y / metrics.minutePx
                val (start, minutes) =
                    if (abs(delta) < CalendarGrid.SNAP / 2f) {
                        CalendarGrid.tapSlot(from, dayStart)
                    } else {
                        CalendarGrid.dragSlot(from, minute, dayStart)
                    }
                DragTarget(picked.day, start, minutes)
            }
            is DragSource.Move -> {
                val block = picked.block
                val start = if (overAllDay()) block.start else CalendarGrid.movedStart(block.start, delta, dayStart)
                DragTarget(column, start, block.minutes)
            }
            is DragSource.Resize -> {
                val block = picked.block
                DragTarget(picked.day, block.start, CalendarGrid.resized(block.start, block.minutes, delta, dayStart))
            }
            is DragSource.AllDay -> {
                val minutes = picked.line.occurrence.plannedMinutes ?: CalendarGrid.SLOT
                DragTarget(column, if (overAllDay()) null else CalendarGrid.tapSlot(minute, dayStart).first, minutes)
            }
        }
    }

    private fun direction(): Pair<Int, Int> {
        val visible = viewport?.takeIf { it.isAttached }?.boundsInWindow() ?: return 0 to 0
        val moved = pointer - origin
        val picked = source
        val sideways = picked is DragSource.Move || picked is DragSource.AllDay
        val x = if (sideways) towards(pointer.x, moved.x, visible.left, visible.right) else 0
        val y = if (overAllDay()) 0 else towards(pointer.y, moved.y, visible.top, visible.bottom)
        return x to y
    }

    /** -1 or 1 when the finger is near the [low] or [high] edge and has moved that way, else 0. */
    private fun towards(
        at: Float,
        moved: Float,
        low: Float,
        high: Float,
    ): Int {
        val edge = metrics.edgePx
        return when {
            moved < -edge / 2 && at < low + edge -> -1
            moved > edge / 2 && at > high - edge -> 1
            else -> 0
        }
    }
}

/** The clock time of a logical minute. */
internal fun WeekModel.timeAt(minute: Int) = TimeMath.timeAt(minute, range.dayStart)
