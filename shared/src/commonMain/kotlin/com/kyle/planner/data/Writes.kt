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

/**
 * Ids of everything that goes with the project: the live items with that `project_id` and all their live descendants
 * (a subtask usually has no `project_id` of its own). The project confirmation counts exactly what delete tombstones.
 */
fun liveProjectItemIds(
    queries: ItemQueries,
    projectId: String,
): List<String> =
    queries
        .selectLive()
        .executeAsList()
        .filter { it.project_id == projectId }
        .flatMap { listOf(it.id) + liveDescendantIds(queries, it.id) }
        .distinct()
