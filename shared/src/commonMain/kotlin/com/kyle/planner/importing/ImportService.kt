package com.kyle.planner.importing

import com.kyle.planner.data.Planner
import com.kyle.planner.data.Tx
import com.kyle.planner.data.toDomain
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.planning.DoneState
import com.kyle.planner.planning.SortKeys
import kotlinx.coroutines.withContext

/**
 * Project import (white paper "Project import", D40: the file wins). Rows are matched on `externalId`. New rows are
 * added; an existing project gets the file's name, an existing task its title, notes, due date and done state. Nothing
 * is deleted or moved, trashed rows are left in the trash, and no occurrence, schedule or time entry is read into or
 * written by this: an imported done state is kept on the task itself ([Item.doneOverride]).
 */
class ImportService(
    private val planner: Planner,
) {
    private val db = planner.db

    /** What [apply] would do; writes nothing. */
    suspend fun preview(file: ImportFile): ImportSummary = withContext(planner.context) { plan(file).summary }

    /** Imports [file] in one transaction: all of it or nothing. */
    suspend fun apply(file: ImportFile): ImportSummary =
        planner.writer.write { write ->
            // planned again here, so that what is written is what the database holds now
            val planned = plan(file)
            planned.writeTo(write)
            planned.summary
        }

    private fun plan(file: ImportFile): ImportPlan {
        val projects =
            db.projectQueries
                .selectAll()
                .executeAsList()
                .map { it.toDomain() }
        val items =
            db.itemQueries
                .selectAll()
                .executeAsList()
                .map { it.toDomain() }
        val withDoneDay =
            db.occurrenceQueries
                .selectDoneItemIds()
                .executeAsList()
                .toSet()
        val plan =
            ImportPlan(
                // a live row beats a trashed one with the same key (only a merge could produce two)
                byExternalId(projects.sortedBy { it.deleted }) { it.externalId },
                byExternalId(items.sortedBy { it.deleted }) { it.externalId },
                DoneState.doneItemIds(withDoneDay, items),
                planner.ids::newId,
            )
        file.projects.forEach { plan.project(it) }
        return plan
    }

    /** The first row per key: a live one beats a trashed one (only a merge could produce two). */
    private fun <T> byExternalId(
        rows: List<T>,
        key: (T) -> String?,
    ): Map<String, T> = rows.mapNotNull { row -> key(row)?.let { it to row } }.distinctBy { it.first }.toMap()

    private fun ImportPlan.writeTo(write: Tx) {
        val lastProject =
            db.projectQueries
                .selectLive()
                .executeAsList()
                .maxOfOrNull { it.sort_key }
        val projectKeys = keysAfter(lastProject, newProjects.size)
        newProjects.forEachIndexed { i, project -> write.projects.create(project.copy(sortKey = projectKeys[i])) }
        val lastItem =
            db.itemQueries
                .selectLive()
                .executeAsList()
                .maxOfOrNull { it.sort_key }
        val itemKeys = keysAfter(lastItem, newItems.size)
        // parents come before their subtasks, as they are in the file
        newItems.forEachIndexed { i, item -> write.items.create(item.copy(sortKey = itemKeys[i])) }
        renamedProjects.forEach { (id, name) -> write.projects.update(id) { it.copy(name = name) } }
        changedItems.forEach { (id, change) -> write.items.update(id, change) }
    }

    /** [count] increasing sort keys after [last] (a common prefix, so that they stay short). */
    private fun keysAfter(
        last: String?,
        count: Int,
    ): List<String> {
        val prefix = SortKeys.between(last, null) ?: (last.orEmpty() + "V")
        return SortKeys.spread(count).map { prefix + it }
    }
}

/** The writes and counts of one import, worked out against the rows that have an `externalId`. */
private class ImportPlan(
    private val projects: Map<String, Project>,
    private val items: Map<String, Item>,
    private val doneIds: Set<String>,
    private val newId: () -> String,
) {
    val newProjects = mutableListOf<Project>()
    val newItems = mutableListOf<Item>()
    val renamedProjects = mutableListOf<Pair<String, String>>()
    val changedItems = mutableListOf<Pair<String, (Item) -> Item>>()
    var summary = ImportSummary()
        private set

    /** Where the tasks of a list go; [trashed] when the project or parent task is in the trash. */
    private data class Place(
        val projectId: String? = null,
        val parentId: String? = null,
        val trashed: Boolean = false,
    )

    fun project(row: ImportProject) {
        if (row.notes.isNotBlank()) summary = summary.copy(projectNotesIgnored = summary.projectNotesIgnored + 1)
        val match = projects[row.externalId]
        val place =
            when {
                match == null -> {
                    val project = Project(newId(), row.name, externalId = row.externalId)
                    newProjects += project
                    summary = summary.copy(projectsAdded = summary.projectsAdded + 1)
                    Place(projectId = project.id)
                }
                match.deleted -> {
                    summary = summary.copy(trashedProjects = summary.trashedProjects + 1)
                    Place(trashed = true)
                }
                else -> {
                    if (match.name != row.name) {
                        renamedProjects += match.id to row.name
                        summary = summary.copy(projectsUpdated = summary.projectsUpdated + 1)
                    } else {
                        summary = summary.copy(unchanged = summary.unchanged + 1)
                    }
                    Place(projectId = match.id)
                }
            }
        row.tasks.forEach { task(it, place) }
    }

    private fun task(
        row: ImportTask,
        place: Place,
    ) {
        val match = items[row.externalId]
        val below =
            when {
                match == null && place.trashed -> {
                    summary = summary.copy(skippedUnderTrash = summary.skippedUnderTrash + 1)
                    place
                }
                match == null -> Place(parentId = add(row, place))
                match.deleted -> {
                    summary = summary.copy(trashedTasks = summary.trashedTasks + 1)
                    Place(trashed = true)
                }
                else -> {
                    update(match, row)
                    Place(parentId = match.id)
                }
            }
        row.subtasks.forEach { task(it, below) }
    }

    private fun add(
        row: ImportTask,
        place: Place,
    ): String {
        val item =
            Item(
                newId(),
                ItemKind.TASK,
                row.title,
                notes = row.notes.orEmpty(),
                // as in the app: a subtask belongs to its parent, only a top-level task names the project
                projectId = place.projectId,
                parentId = place.parentId,
                priority = row.priority,
                dueDate = row.dueDate?.value,
                externalId = row.externalId,
                doneOverride = if (row.done) true else null,
            )
        newItems += item
        summary = summary.copy(tasksAdded = summary.tasksAdded + 1)
        return item.id
    }

    private fun update(
        match: Item,
        row: ImportTask,
    ) {
        val wasDone = match.id in doneIds
        val change = { current: Item ->
            current.copy(
                title = row.title,
                notes = row.notes ?: current.notes,
                dueDate = if (row.dueDate != null) row.dueDate.value else current.dueDate,
                doneOverride = if (row.done != wasDone) row.done else current.doneOverride,
            )
        }
        if (change(match) == match) {
            summary = summary.copy(unchanged = summary.unchanged + 1)
            return
        }
        changedItems += match.id to change
        summary =
            summary.copy(
                tasksUpdated = summary.tasksUpdated + 1,
                markedDone = summary.markedDone + if (row.done && !wasDone) 1 else 0,
                reopened = summary.reopened + if (!row.done && wasDone) 1 else 0,
            )
    }
}
