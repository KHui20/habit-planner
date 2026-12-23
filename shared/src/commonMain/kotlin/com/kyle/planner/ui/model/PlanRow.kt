package com.kyle.planner.ui.model

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Project
import com.kyle.planner.planning.BacklogNode
import com.kyle.planner.planning.ProjectTree

/** One row of the Plan tab's flattened list. */
sealed interface PlanRow {
    val key: String

    /** A project header ([project] is null for the "inbox" of tasks without a project); [hidden]: its list is folded away. */
    data class Header(
        val project: Project?,
        val empty: Boolean,
        val hidden: Boolean = false,
    ) : PlanRow {
        override val key: String get() = "project_" + (project?.id ?: "inbox")
    }

    /** A task or subtask, [depth] levels under its project; [parentTitle] is shown for a subtask listed at the top. */
    data class Node(
        val node: BacklogNode,
        val depth: Int,
        val expanded: Boolean,
        val parentTitle: String? = null,
    ) : PlanRow {
        override val key: String get() = "node_" + node.item.id
    }

    data object HabitsHeader : PlanRow {
        override val key: String get() = "habits"
    }

    data class Habit(
        val item: Item,
        val repeat: String,
    ) : PlanRow {
        override val key: String get() = "habit_" + item.id
    }
}

/**
 * Flattens the project [trees] (children only under [expanded] nodes) and then the [habits] into rows. [repeatOf]
 * labels a habit's repeat rule; [titleOf] gives a parent's title for a subtask that is listed at the top level. The
 * projects in [hidden] keep their header but none of their tasks.
 */
fun planRows(
    trees: List<ProjectTree>,
    habits: List<Item>,
    expanded: Set<String>,
    repeatOf: (Item) -> String = { "Habit" },
    titleOf: (String) -> String? = { null },
    hidden: Set<String> = emptySet(),
): List<PlanRow> {
    val rows = mutableListOf<PlanRow>()

    fun visit(
        node: BacklogNode,
        depth: Int,
    ) {
        val open = node.item.id in expanded
        val parent =
            node.item.parentId
                ?.takeIf { depth == 0 }
                ?.let(titleOf)
        rows.add(PlanRow.Node(node, depth, open, parent))
        if (open) node.children.forEach { visit(it, depth + 1) }
    }
    for (tree in trees) {
        val folded = tree.project?.id in hidden
        rows.add(PlanRow.Header(tree.project, tree.roots.isEmpty(), folded))
        if (!folded) tree.roots.forEach { visit(it, 0) }
    }
    if (habits.isNotEmpty()) {
        rows.add(PlanRow.HabitsHeader)
        habits.sortedWith(compareBy({ it.sortKey }, { it.id })).forEach { rows.add(PlanRow.Habit(it, repeatOf(it))) }
    }
    return rows
}
