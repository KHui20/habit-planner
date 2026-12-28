package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.datetime.LocalDate
import kotlin.test.assertEquals

/** What the user can see of a database, and the ways the history tests change it. */
internal class Undoable(
    val t: TestPlanner = TestPlanner("d"),
) {
    val env = AppEnv(t.planner)
    val planner = env.planner
    val planning = env.planning
    val writer = planner.writer

    companion object {
        val THU = LocalDate(2026, 12, 24)
        val FRI = LocalDate(2026, 12, 25)
        val SAT = LocalDate(2026, 12, 26)
        val NEXT_MON = LocalDate(2026, 12, 28)
    }

    /**
     * Every row and field the user can see, plus how the trash is grouped. Sync bookkeeping (change log, clocks) and
     * rows that cannot be seen (deleted lines, rules and time entries; rows whose creation was undone) are left out.
     */
    suspend fun snapshot(): Map<String, Any?> {
        val marks = t.rows("field_clock").filter { it[2] == "undone" && it[5] == "true" }

        fun undone(entity: String) = marks.filter { it[0] == entity }.map { it[1] }.toSet()

        fun rows(table: String) = t.rows(table)

        fun deletedAt(table: String) = columns(table).indexOf("deleted")

        fun trashable(
            table: String,
            entity: String,
        ) = rows(table).filterNot { it[deletedAt(table)] == "1" && it[0] in undone(entity) }

        fun alive(table: String) = rows(table).filter { it[deletedAt(table)] != "1" }

        val cascadeClocks = t.rows("field_clock").filter { it[0] == "day" && it[2] == "cascadeTimes" }.associate { it[1] to it[3] }
        val unsetDays =
            marks
                .filter { it[0] == "day" && (cascadeClocks[it[1]] ?: "") < it[3]!! }
                .map { it[1] }
                .toSet()
        return mapOf(
            "project" to trashable("project", "project"),
            "item" to trashable("item", "item"),
            "schedule" to alive("schedule"),
            "occurrence" to alive("occurrence"),
            "time_entry" to alive("time_entry"),
            "settings" to rows("settings").ifEmpty { listOf(listOf("global", "00:00", "1", null)) },
            "day_setting" to rows("day_setting").filter { it[0] !in unsetDays },
            "trash" to
                planner.trash.index().groups().sortedBy { it.root.id }.map { group ->
                    Triple(group.root, group.members.map { it.ref to it.depth }, group.blockedBy)
                },
        )
    }

    private fun columns(table: String): List<String> =
        when (table) {
            "project" -> listOf("id", "name", "color", "archived", "sort_key", "deleted")
            "item" ->
                listOf(
                    "id",
                    "kind",
                    "title",
                    "notes",
                    "project_id",
                    "parent_id",
                    "priority",
                    "due_date",
                    "default_start_time",
                    "default_minutes",
                    "target_minutes",
                    "sort_key",
                    "archived",
                    "deleted",
                )
            "schedule" -> listOf("id", "item_id", "rule", "start_date", "end_date", "deleted")
            "occurrence" ->
                listOf(
                    "id",
                    "item_id",
                    "date",
                    "status",
                    "moved_to",
                    "planned_start",
                    "planned_minutes",
                    "start_day_offset",
                    "sort_key",
                    "completed_at",
                    "pushed",
                    "deleted",
                )
            else -> listOf("id", "occurrence_id", "started_at", "ended_at", "manual", "deleted")
        }

    /**
     * Makes one user change and checks that it is exactly one step, and that Undo and Redo, twice over, give back the
     * very states before and after it.
     */
    suspend fun <R> roundTrip(
        what: String,
        change: suspend () -> R,
    ): R {
        t.clock.nowMs += 1_000
        val before = snapshot()
        val depth = writer.history.depth
        val result = change()
        val after = snapshot()
        check(after != before) { "$what changed nothing" }
        assertEquals(minOf(depth + 1, UNDO_LIMIT), writer.history.depth, "$what: steps")
        repeat(2) { pass ->
            t.clock.nowMs += 1_000
            assertEquals(ReplayResult.DONE, writer.undo(), "$what: undo $pass")
            assertEquals(before, snapshot(), "$what: after undo $pass")
            t.clock.nowMs += 1_000
            assertEquals(ReplayResult.DONE, writer.redo(), "$what: redo $pass")
            assertEquals(after, snapshot(), "$what: after redo $pass")
        }
        return result
    }

    // ---------------- making data ----------------

    suspend fun task(
        title: String,
        date: LocalDate? = THU,
        start: String = "",
        minutes: String = "",
        project: String? = null,
    ): Item =
        Commands.quickAdd(
            env,
            QuickAddDraft(title = title, start = start, minutes = minutes, projectId = project, placeOnDay = date != null),
            date ?: THU,
        )

    suspend fun habit(
        title: String,
        start: String = "",
    ): Item =
        Commands.quickAdd(
            env,
            QuickAddDraft(title = title, kind = ItemKind.HABIT, start = start, repeat = RepeatDraft(RepeatKind.DAILY)),
            THU,
        )

    suspend fun project(
        id: String,
        externalId: String? = null,
    ): Project = Project(id, id.uppercase(), sortKey = id, externalId = externalId).also { planner.projects.create(it) }

    fun importFile(
        vararg tasks: ImportTask,
        name: String = "Imported",
        project: String = "p-1",
    ) = importFile(tasks.toList(), name, project)

    fun importFile(
        tasks: List<ImportTask>,
        name: String = "Imported",
        project: String = "p-1",
    ) = ImportFile(listOf(ImportProject(project, name, tasks = tasks)))

    suspend fun firstTimed(date: LocalDate) =
        planning.days
            .day(date)
            .timed
            .first()

    suspend fun idOf(externalId: String): String =
        planner.db.itemQueries
            .selectByExternalId(externalId)
            .executeAsList()
            .single()
}
