package com.kyle.planner.ui.model

/** Drag-to-reorder arithmetic for lists of rows with known heights. */
object Reorder {
    /** The index a row dragged from [from] by [offset] pixels lands on: it passes a neighbour once past half its height. */
    fun target(
        from: Int,
        offset: Float,
        heights: Map<Int, Int>,
        size: Int,
    ): Int {
        var to = from
        var remaining = offset
        val step = if (offset > 0f) 1 else -1

        fun passes(): Boolean {
            val h = heights[to + step] ?: return false
            return (to + step) in 0 until size && step * remaining >= h / 2f
        }
        while (passes()) {
            remaining -= (heights[to + step] ?: 0) * step
            to += step
        }
        return to
    }

    /** How far (in pixels) the row at [index] shifts while the row from [from] is dragged over [to]. */
    fun shift(
        index: Int,
        from: Int,
        to: Int,
        draggedHeight: Int,
    ): Int =
        when {
            from < index && index <= to -> -draggedHeight
            to <= index && index < from -> draggedHeight
            else -> 0
        }
}
