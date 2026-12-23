package com.kyle.planner.importing

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project

/** What an import is worked out against: every row, trashed ones included. */
internal class ImportRows(
    val projects: List<Project>,
    val items: List<Item>,
    /** Tasks that count as done now. */
    val doneIds: Set<String>,
    /** The stored, not-deleted day lines of an item. */
    val linesOf: (String) -> List<Occurrence>,
    /** Whether the item has a repeat rule, ended or not (as the backlog judges "recurring"). */
    val repeats: (String) -> Boolean,
) {
    val projectsById = projects.associateBy { it.id }
    val itemsById = items.associateBy { it.id }
}

/** The writes and counts of one import. */
internal class ImportPlan(
    private val rows: ImportRows,
    private val newId: () -> String,
) {
    // a live row beats a trashed one with the same key (only a merge could produce two)
    private val projects = byExternalId(rows.projects.sortedBy { it.deleted }) { it.externalId }
    private val items = byExternalId(rows.items.sortedBy { it.deleted }) { it.externalId }

    val newProjects = mutableListOf<Project>()
    val newItems = mutableListOf<Item>()
    val restoredProjects = linkedSetOf<String>()
    val restoredItems = linkedSetOf<String>()
    val changedProjects = mutableListOf<Pair<String, (Project) -> Project>>()
    val changedItems = mutableListOf<Pair<String, (Item) -> Item>>()

    /** Day lines to flip: an open one is ticked, a done one unticked. */
    val flippedLines = mutableListOf<Occurrence>()
    private var counts = ImportSummary()

    val summary: ImportSummary
        get() =
            counts.copy(
                projectsRestored = restoredProjects.size,
                tasksRestored = restoredItems.size,
                dayTicks = flippedLines.count { it.status == OccurrenceStatus.OPEN },
                dayUnticks = flippedLines.count { it.status == OccurrenceStatus.DONE },
            )

    /** Where the new tasks of a list go. */
    private data class Place(
        val projectId: String? = null,
        val parentId: String? = null,
    )

    fun project(row: ImportProject) {
        val match = projects[row.externalId]
        val id =
            if (match == null) {
                val notes = row.notes?.ifEmpty { null }
                val project = Project(newId(), row.name, externalId = row.externalId, notes = notes)
                newProjects += project
                counts = counts.copy(projectsAdded = counts.projectsAdded + 1)
                project.id
            } else {
                update(match, row)
                match.id
            }
        row.tasks.forEach { task(it, Place(projectId = id)) }
    }

    private fun update(
        match: Project,
        row: ImportProject,
    ) {
        // notes the file does not mention, and empty ones where there were none, leave the project's alone
        val notes = row.notes?.takeIf { it != match.notes.orEmpty() }
        val changed = match.name != row.name || notes != null
        if (changed) changedProjects += match.id to { it.copy(name = row.name, notes = notes ?: it.notes) }
        when {
            match.deleted -> restoredProjects += match.id
            changed -> counts = counts.copy(projectsUpdated = counts.projectsUpdated + 1)
            else -> counts = counts.copy(unchanged = counts.unchanged + 1)
        }
    }

    private fun task(
        row: ImportTask,
        place: Place,
    ) {
        val match = items[row.externalId]
        val id =
            if (match == null) {
                add(row, place)
            } else {
                restore(match)
                update(match, row)
                match.id
            }
        row.subtasks.forEach { task(it, Place(parentId = id)) }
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
        counts = counts.copy(tasksAdded = counts.tasksAdded + 1)
        return item.id
    }

    /** Takes [match] out of the trash, with the parents and the project it needs to be seen (D48). */
    private fun restore(match: Item) {
        val seen = mutableSetOf<String>()
        var cursor: Item? = match
        var projectId: String? = null
        while (cursor != null && seen.add(cursor.id)) {
            if (cursor.deleted) restoredItems += cursor.id
            if (projectId == null) projectId = cursor.projectId
            cursor = cursor.parentId?.let { rows.itemsById[it] }
        }
        projectId?.let { rows.projectsById[it] }?.takeIf { it.deleted }?.let { restoredProjects += it.id }
    }

    /** What a done state from the file changes: the lines to flip and, if they cannot say it, the override. */
    private class DoneChange(
        val override: Boolean?,
        val lines: List<Occurrence>,
    )

    /** Null if the file agrees with the app, or for a habit, which is done per day. */
    private fun doneChange(
        match: Item,
        done: Boolean,
    ): DoneChange? {
        if (match.kind != ItemKind.TASK || done == (match.id in rows.doneIds)) return null
        val lines = rows.linesOf(match.id)
        // moved-away and skipped lines are never flipped, nor are the days of a repeating task (D47)
        val from = if (done) OccurrenceStatus.OPEN else OccurrenceStatus.DONE
        val flipped = if (rows.repeats(match.id)) emptyList() else lines.filter { it.status == from }
        val doneAfter = lines.count { it.status == OccurrenceStatus.DONE } + if (done) flipped.size else -flipped.size
        val needed = match.doneOverride != null || (doneAfter > 0) != done
        return DoneChange(if (needed) done else null, flipped)
    }

    private fun update(
        match: Item,
        row: ImportTask,
    ) {
        val done = doneChange(match, row.done)
        val change = { current: Item ->
            current.copy(
                title = row.title,
                notes = row.notes ?: current.notes,
                dueDate = if (row.dueDate != null) row.dueDate.value else current.dueDate,
                doneOverride = done?.override ?: current.doneOverride,
            )
        }
        val changed = change(match) != match
        if (changed) changedItems += match.id to change
        if (done != null) {
            flippedLines += done.lines
            counts =
                counts.copy(
                    markedDone = counts.markedDone + if (row.done) 1 else 0,
                    reopened = counts.reopened + if (row.done) 0 else 1,
                )
        }
        // a restored row is counted as restored, not also as updated
        if (match.deleted) return
        counts =
            if (changed || done != null) {
                counts.copy(tasksUpdated = counts.tasksUpdated + 1)
            } else {
                counts.copy(unchanged = counts.unchanged + 1)
            }
    }
}

/** The first row per key. */
private fun <T> byExternalId(
    rows: List<T>,
    key: (T) -> String?,
): Map<String, T> = rows.mapNotNull { row -> key(row)?.let { it to row } }.distinctBy { it.first }.toMap()
