package com.kyle.planner.planning

/**
 * Pure cascade arithmetic over a day's timed [Slot]s (D15): gaps after an item travel with it, resizing repacks
 * downstream items back to back, and nothing ever overlaps.
 */
object Cascade {
    fun resize(
        slots: List<Slot>,
        id: String,
        minutes: Int,
    ): List<Slot> {
        val index = indexOf(slots, id)
        val resized = slots.map { if (it.id == id) it.copy(minutes = minutes) else it }
        return repack(resized, index + 1, gaps(slots), anchor(slots))
    }

    fun move(
        slots: List<Slot>,
        id: String,
        toIndex: Int,
    ): List<Slot> {
        val from = indexOf(slots, id)
        val moved = slots[from]
        val order = (slots - moved).toMutableList()
        order.add(toIndex.coerceIn(0, order.size), moved)
        return repack(order, minOf(from, order.indexOf(moved)), gaps(slots), anchor(slots))
    }

    /** Puts [id] at [start] (or right after the previous line if that is later) and pushes later lines just far enough. */
    fun place(
        slots: List<Slot>,
        id: String,
        start: Int,
        minutes: Int,
    ): List<Slot> {
        val others = slots.filter { it.id != id }
        val index = others.indexOfFirst { it.start > start }.let { if (it < 0) others.size else it }
        val placed = Slot(id, maxOf(start, others.getOrNull(index - 1)?.end ?: start), minutes)
        val result = (others.take(index) + placed + others.drop(index)).toMutableList()
        for (k in index + 1 until result.size) {
            result[k] = result[k].copy(start = maxOf(result[k].start, result[k - 1].end))
        }
        return result
    }

    /**
     * Undo-move settling: [id] returns to the earliest free start at or after [start], never later than where it is
     * now, and never overlapping another line.
     */
    fun settle(
        slots: List<Slot>,
        id: String,
        start: Int,
    ): List<Slot> {
        val item = slots[indexOf(slots, id)]
        var at = start
        for (other in slots.filter { it.id != id }.sortedBy { it.start }) {
            if (other.start < item.minutes + at && other.end > at) at = other.end
        }
        val settled = item.copy(start = minOf(at, item.start))
        return slots.map { if (it.id == id) settled else it }.sortedWith(compareBy({ it.start }, { it.id }))
    }

    fun remove(
        slots: List<Slot>,
        id: String,
    ): List<Slot> {
        val index = indexOf(slots, id)
        return repack(slots.filter { it.id != id }, index, gaps(slots), anchor(slots))
    }

    /** Gap after each line (to the next), keyed by the earlier line's id. */
    private fun gaps(slots: List<Slot>): Map<String, Int> = slots.zipWithNext { a, b -> a.id to maxOf(0, b.start - a.end) }.toMap()

    private fun anchor(slots: List<Slot>): Int = slots.first().start

    private fun indexOf(
        slots: List<Slot>,
        id: String,
    ): Int {
        val index = slots.indexOfFirst { it.id == id }
        require(index >= 0) { "no timed item $id" }
        return index
    }

    private fun repack(
        order: List<Slot>,
        from: Int,
        gaps: Map<String, Int>,
        anchor: Int,
    ): List<Slot> {
        val result = order.toMutableList()
        for (k in from until result.size) {
            val start = if (k == 0) anchor else result[k - 1].end + (gaps[result[k - 1].id] ?: 0)
            result[k] = result[k].copy(start = start)
        }
        return result
    }
}
