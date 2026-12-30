package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Project

/** A project or an item, as the trash names it. */
data class TrashRef(
    val id: String,
    val isProject: Boolean = false,
)

/** One row of a [TrashGroup]; [depth] is how far it sits under the group's root (0). */
data class TrashMember(
    val ref: TrashRef,
    val title: String,
    val depth: Int,
    val item: Item? = null,
)

/**
 * What was deleted together, and so comes back together: [members] starts with the root and lists the rest under
 * their parents. [blockedBy] is what has to be restored first, because it was deleted later and holds this group.
 */
data class TrashGroup(
    val root: TrashRef,
    val members: List<TrashMember>,
    val blockedBy: TrashRef?,
    val blockedByTitle: String?,
    val deletedClock: String,
)

/**
 * Reads the trash. "Deleted together" comes from the clocks of the `deleted` fields: a delete tombstones the root
 * first and then what is under it (see `ItemWrites`, `ProjectWrites`), so a deleted row belongs to its deleted parent
 * (or project) when its clock is later than that one's; an earlier clock was a delete of its own. An import that
 * restores only part of a subtree leaves the rest as groups of their own.
 *
 * [items] and [projects] hold every row, deleted ones included; [clocks] the `deleted` clock of each, and [since] the
 * clock that dates a delete, which Undo and Redo keep (see [deletedSince]). The groups are listed by their date.
 */
class TrashIndex(
    items: List<Item>,
    projects: List<Project>,
    private val clocks: Map<TrashRef, String>,
    private val since: Map<TrashRef, String> = clocks,
) {
    private val items = items.associateBy { it.id }
    private val projects = projects.associateBy { it.id }
    private val rootOfDeleted: Map<TrashRef, TrashRef> =
        (
            projects.filter { it.deleted }.map { TrashRef(it.id, true) } +
                items.filter { it.deleted }.map { TrashRef(it.id) }
        ).associateWith(::findRoot)

    /** The root of the group [ref] was deleted with; null if it is not deleted. */
    fun rootOf(ref: TrashRef): TrashRef? = rootOfDeleted[ref]

    fun title(ref: TrashRef): String = (if (ref.isProject) projects[ref.id]?.name else items[ref.id]?.title).orEmpty()

    /** All groups, the latest delete first. */
    fun groups(): List<TrashGroup> =
        rootOfDeleted.entries
            .groupBy({ it.value }, { it.key })
            .map { (root, refs) -> group(root, refs.toSet()) }
            .sortedWith(compareByDescending<TrashGroup> { it.deletedClock }.thenBy { it.root.id })

    /** The group whose root is [root]; null if [root] is not the root of one. */
    fun group(root: TrashRef): TrashGroup? {
        if (rootOfDeleted[root] != root) return null
        return group(root, rootOfDeleted.filterValues { it == root }.keys)
    }

    private fun group(
        root: TrashRef,
        refs: Set<TrashRef>,
    ): TrashGroup {
        val rows = refs.filter { !it.isProject }.mapNotNull { items[it.id] }
        val ids = rows.mapTo(mutableSetOf()) { it.id }
        val children =
            rows
                .filter { it.parentId in ids }
                .sortedWith(ORDER)
                .groupBy { it.parentId }
        val members = mutableListOf<TrashMember>()
        val seen = mutableSetOf<String>()

        fun add(
            item: Item,
            depth: Int,
        ) {
            if (!seen.add(item.id)) return
            members += TrashMember(TrashRef(item.id), item.title, depth, item)
            children[item.id].orEmpty().forEach { add(it, depth + 1) }
        }

        if (root.isProject) {
            members += TrashMember(root, title(root), 0)
            rows.filter { it.parentId !in ids }.sortedWith(ORDER).forEach { add(it, 1) }
        } else {
            items[root.id]?.let { add(it, 0) }
        }
        // only a parent cycle can leave some out
        rows.sortedWith(ORDER).forEach { add(it, 1) }
        val blocker = blockerOf(root)
        return TrashGroup(root, members, blocker, blocker?.let(::title), since[root].orEmpty())
    }

    /** The item and its parents, nearest first (cycle-safe). */
    private fun chain(item: Item): Sequence<Item> {
        val seen = mutableSetOf<String>()
        return generateSequence(item) { it.parentId?.let(items::get) }.takeWhile { seen.add(it.id) }
    }

    private fun projectOf(item: Item): Project? = chain(item).firstNotNullOfOrNull { it.projectId }?.let(projects::get)

    private fun clock(
        id: String,
        isProject: Boolean = false,
    ): String = clocks[TrashRef(id, isProject)].orEmpty()

    private fun findRoot(ref: TrashRef): TrashRef {
        val start = if (ref.isProject) null else items[ref.id]
        if (start == null) return ref
        // climb while the parent was deleted before this row, that is, took it along
        var top: Item = start
        for (parent in chain(start).drop(1)) {
            if (!parent.deleted || clock(parent.id) >= clock(top.id)) break
            top = parent
        }
        val project = projectOf(top)
        return if (project != null && project.deleted && clock(project.id, true) < clock(top.id)) {
            TrashRef(project.id, true)
        } else {
            TrashRef(top.id)
        }
    }

    private fun blockerOf(root: TrashRef): TrashRef? {
        val item = (if (root.isProject) null else items[root.id]) ?: return null
        val parent = chain(item).drop(1).firstOrNull { it.deleted }
        if (parent != null) return rootOfDeleted[TrashRef(parent.id)]
        return projectOf(item)?.takeIf { it.deleted }?.let { TrashRef(it.id, true) }
    }

    private companion object {
        val ORDER = compareBy<Item>({ it.sortKey }, { it.id })
    }
}
