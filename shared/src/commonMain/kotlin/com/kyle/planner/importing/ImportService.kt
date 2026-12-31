package com.kyle.planner.importing

import com.kyle.planner.data.Planner
import com.kyle.planner.data.Tx
import com.kyle.planner.data.gone
import com.kyle.planner.data.toDomain
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.DoneState
import com.kyle.planner.planning.SortKeys
import kotlinx.coroutines.withContext

/**
 * Project import (white paper "Project import"; D40: the file wins). Rows are matched on `externalId`. New rows are
 * added; an existing project gets the file's name and notes, an existing task its title, notes, due date and done state. A matched
 * row in the trash is restored, with the parents it needs (D48); nothing is ever deleted or moved. A changed done state
 * also ticks or unticks the task's day lines (D47): only their status and completion time, never a planned time, a
 * schedule or a time entry.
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
        val plan = ImportPlan(rows(), planner.ids::newId)
        file.projects.forEach { plan.project(it) }
        return plan
    }

    private fun rows(): ImportRows {
        // what the trash purge left as a stub, and what was undone, is gone for the file: its rows are added afresh
        val gone = db.gone()
        val items =
            db.itemQueries
                .selectAll()
                .executeAsList()
                .filter { it.id !in gone.items || !it.deleted }
                .map { it.toDomain() }
        val withDoneDay =
            db.occurrenceQueries
                .selectDoneItemIds()
                .executeAsList()
                .toSet()
        return ImportRows(
            db.projectQueries
                .selectAll()
                .executeAsList()
                .filter { it.id !in gone.projects || !it.deleted }
                .map { it.toDomain() },
            items,
            DoneState.doneItemIds(withDoneDay, items),
            linesOf = ::linesOf,
            repeats = { id ->
                db.scheduleQueries
                    .selectForItem(id)
                    .executeAsList()
                    .isNotEmpty()
            },
        )
    }

    private fun linesOf(itemId: String): List<Occurrence> =
        db.occurrenceQueries
            .selectForItem(itemId)
            .executeAsList()
            .map { it.toDomain() }
            // a deleted day is not ticked or unticked by a file
            .filterNot { it.removed }

    private fun ImportPlan.writeTo(write: Tx) {
        restoredProjects.forEach { id -> write.projects.update(id) { it.copy(deleted = false) } }
        restoredItems.forEach { id -> write.items.update(id) { it.copy(deleted = false) } }
        add(write)
        changedProjects.forEach { (id, change) -> write.projects.update(id, change) }
        changedItems.forEach { (id, change) -> write.items.update(id, change) }
        flip(write, flippedLines)
    }

    /** New rows go after what is there, in the order of the file (so parents come before their subtasks). */
    private fun ImportPlan.add(write: Tx) {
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
        newItems.forEachIndexed { i, item -> write.items.create(item.copy(sortKey = itemKeys[i])) }
    }

    private fun flip(
        write: Tx,
        lines: List<Occurrence>,
    ) {
        val now = planner.dayClock.now()
        lines.forEach { line ->
            val tick = line.status == OccurrenceStatus.OPEN
            write.occurrences.update(line.itemId, line.date) {
                it.copy(
                    status = if (tick) OccurrenceStatus.DONE else OccurrenceStatus.OPEN,
                    completedAt = if (tick) now else null,
                )
            }
        }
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
