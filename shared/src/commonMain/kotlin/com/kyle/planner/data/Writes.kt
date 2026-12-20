package com.kyle.planner.data

import com.kyle.planner.db.ItemQueries

/** Ids of the not-deleted descendants of [id] (breadth first; safe against parent cycles). */
fun liveDescendantIds(
    queries: ItemQueries,
    id: String,
): List<String> {
    val seen = mutableSetOf(id)
    val live = mutableListOf<String>()
    val queue = ArrayDeque(listOf(id))
    while (queue.isNotEmpty()) {
        queries
            .selectChildIds(queue.removeFirst())
            .executeAsList()
            .filter { seen.add(it.id) }
            .forEach { child ->
                queue += child.id
                if (!child.deleted) live += child.id
            }
    }
    return live
}
