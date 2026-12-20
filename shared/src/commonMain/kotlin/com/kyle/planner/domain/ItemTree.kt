package com.kyle.planner.domain

import com.kyle.planner.sync.Hlc

object ItemTree {
    /**
     * Breaks parent cycles a merge may have created (read-time normalisation, behaviour-rules §9).
     * In each cycle the item whose parent edge has the oldest clock ([edgeClock], null first; ties by id)
     * becomes top level.
     */
    fun breakParentCycles(
        items: List<Item>,
        edgeClock: (String) -> Hlc?,
    ): List<Item> {
        val byId = items.associateBy { it.id }
        val done = mutableSetOf<String>()
        val detached = mutableSetOf<String>()
        for (start in items) {
            val path = linkedSetOf<String>()
            var id: String? = start.id
            while (id != null && id in byId && id !in done) {
                if (!path.add(id)) break
                id = byId.getValue(id).parentId
            }
            if (id != null && id in path) {
                val cycle = path.dropWhile { it != id }
                val oldestEdgeFirst = compareBy(nullsFirst(naturalOrder<Hlc>())) { childId: String -> edgeClock(childId) }
                detached += cycle.minWith(oldestEdgeFirst.thenBy { it })
            }
            done += path
        }
        if (detached.isEmpty()) return items
        return items.map { if (it.id in detached) it.copy(parentId = null) else it }
    }
}
