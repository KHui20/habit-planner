package com.kyle.planner.planning

import com.kyle.planner.data.TestPlanner
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.db.Time_entry
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.ProjectContents
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val MINUTE = 60_000L

/** T-018: deleting, editing and reordering projects (dates around the test clock, Thursday 2026-12-24). */
class ProjectCommandsTest {
    private val tue = LocalDate(2026, 12, 22)
    private val wed = LocalDate(2026, 12, 23)
    private val thu = LocalDate(2026, 12, 24)
    private val fri = LocalDate(2026, 12, 25)

    private class Setup {
        val t = TestPlanner("d")
        val env = AppEnv(t.planner)

        suspend fun project(
            id: String,
            sortKey: String,
        ) = env.planner.projects.create(Project(id, id.uppercase(), sortKey = sortKey))

        suspend fun task(
            title: String,
            project: String?,
            date: LocalDate,
            onDay: Boolean = true,
            start: String = "",
            minutes: String = "",
        ): Item =
            Commands.quickAdd(
                env,
                QuickAddDraft(title = title, projectId = project, placeOnDay = onDay, start = start, minutes = minutes),
                date,
            )

        suspend fun titles(date: LocalDate) =
            env.planning.days
                .day(date)
                .lines
                .map { it.item.title }

        fun deletedClock(
            entity: String,
            id: String,
        ): String =
            t.planner.db.fieldClockQueries
                .select(entity, id, "deleted")
                .executeAsOne()
                .hlc

        fun isDeleted(itemId: String): Boolean =
            t.planner.db.itemQueries
                .selectById(itemId)
                .executeAsOne()
                .deleted
    }

    private fun setup(block: suspend Setup.() -> Unit) = runTest { Setup().block() }

    @Test
    fun deletingAProjectTrashesItsTasksSubtasksAndHabitsAndNothingElse() =
        setup {
            project("p", "a")
            project("q", "b")
            val task = task("Task", "p", thu, onDay = false)
            val sub = Commands.addSubtask(env, task, "Sub")
            val subSub = Commands.addSubtask(env, sub, "SubSub")
            val habit =
                Commands.quickAdd(
                    env,
                    QuickAddDraft(title = "Habit", kind = ItemKind.HABIT, projectId = "p", repeat = RepeatDraft(RepeatKind.DAILY)),
                    thu,
                )
            val other = task("Other", "q", thu)
            val inbox = task("Inbox", null, thu)
            assertEquals(ProjectContents(tasks = 3, habits = 1), env.planner.projects.contents("p"))
            val before = t.rows("item").size

            env.planner.projects.delete("p")

            assertNull(env.planner.projects.get("p"))
            listOf(task, sub, subSub, habit).forEach { assertTrue(isDeleted(it.id), it.title) }
            listOf(other, inbox).forEach { assertNotNull(env.planner.items.get(it.id), it.title) }
            assertEquals(before, t.rows("item").size, "tombstones only: no row is removed")
            assertEquals(listOf("Inbox", "Other"), titles(thu).sorted())
            assertEquals(emptyList(), titles(fri).filter { it == "Habit" })
            assertEquals(
                listOf(null, "q"),
                env.planning.backlog
                    .observeTree()
                    .first()
                    .map { it.project?.id },
            )
            assertEquals(
                emptyList(),
                env.planning.stats
                    .streaks()
                    .keys
                    .toList(),
            )
        }

    @Test
    fun theTaskOnADayDisappearsItsTimerStopsAtTheDeleteAndTheMinutesStay() =
        setup {
            project("p", "a")
            val logged = task("Logged", "p", thu)
            env.planning.timeLog.logTime(logged.id, thu, 25)
            val running = task("Running", "p", thu)
            val missed = task("Missed", "p", tue)
            env.planning.days.startTimer(running.id, thu)
            t.clock.nowMs += 10 * MINUTE
            val minutes = env.planning.stats.summary(thu, thu)
            assertEquals(35, minutes.minutes)
            assertEquals(
                listOf(missed.id),
                env.planning.days
                    .day(thu)
                    .missed
                    .map { it.item.id },
            )

            env.planner.projects.delete("p")
            t.clock.nowMs += 60 * MINUTE

            assertEquals(emptyList(), titles(thu))
            assertEquals(
                emptyList(),
                env.planning.days
                    .day(thu)
                    .missed,
            )
            val entries =
                t.planner.db.timeEntryQueries
                    .selectOfTrashedProjects(::Time_entry)
                    .executeAsList()
                    .mapNotNull { it.toDomainOrNull() }
            assertEquals(2, entries.size, "time entries are kept")
            assertEquals(Instant.fromEpochMilliseconds(t.clock.nowMs - 60 * MINUTE), entries.single { !it.manual }.endedAt)
            val after = env.planning.stats.summary(thu, thu)
            assertEquals(35, after.minutes)
            assertEquals(25L, after.minutesByItem[logged.id])
            assertEquals(10L, after.minutesByItem[running.id])
        }

    @Test
    fun movedLinesOfTheProjectDisappearAndAnotherItemsUndoStillWorks() =
        setup {
            project("p", "a")
            val moved = task("Moved", "p", wed)
            env.planning.days.moveToDate(moved.id, wed, thu)
            // Another item moved onto a day where it pushes a project line: its Undo must survive the delete.
            val pushed = task("Pushed", "p", fri, start = "09:15", minutes = "60")
            val other = task("Other", null, thu, start = "09:00", minutes = "30")
            env.planning.days.moveToDate(other.id, thu, fri)
            assertEquals(listOf("Other", "Pushed"), titles(fri))
            val source =
                env.planning.days
                    .day(thu)
                    .lines
                    .single { it.item.id == other.id }
            assertEquals(listOf(pushed.id), source.occurrence.pushed.map { it.itemId })

            env.planner.projects.delete("p")

            assertEquals(emptyList(), titles(wed))
            assertEquals(listOf("Other"), titles(thu))
            assertEquals(listOf("Other"), titles(fri))
            assertTrue(isDeleted(pushed.id))
            assertTrue(env.planning.days.undoMove(other.id, thu))
            assertEquals(listOf("Other"), titles(thu))
            assertEquals(emptyList(), titles(fri))
        }

    @Test
    fun whatWasAlreadyInTheTrashKeepsAnOlderDeleteClockThanTheProject() =
        setup {
            project("p", "a")
            val gone = task("Gone before", "p", thu, onDay = false)
            val goneSub = Commands.addSubtask(env, gone, "Gone before, sub")
            env.planner.items.delete(gone.id)
            val kept = task("With the project", "p", thu, onDay = false)
            val keptSub = Commands.addSubtask(env, kept, "With the project, sub")
            assertEquals(ProjectContents(tasks = 2, habits = 0), env.planner.projects.contents("p"))

            env.planner.projects.delete("p")

            val projectClock = deletedClock("project", "p")
            listOf(gone, goneSub).forEach { assertTrue(deletedClock("item", it.id) < projectClock, it.title) }
            listOf(kept, keptSub).forEach { assertTrue(deletedClock("item", it.id) > projectClock, it.title) }

            // A second delete must not move the project's clock past its items'.
            env.planner.projects.delete("p")
            assertEquals(projectClock, deletedClock("project", "p"))
        }

    @Test
    fun timeOfATaskDeletedBeforeTheProjectStaysOutOfTheTotals() =
        setup {
            project("p", "a")
            val gone = task("Gone before", "p", thu)
            env.planning.timeLog.logTime(gone.id, thu, 7)
            env.planner.items.delete(gone.id)
            val kept = task("With the project", "p", thu)
            val sub = Commands.addSubtask(env, kept, "Sub")
            env.planning.backlog.addToDay(sub.id, thu)
            env.planning.timeLog.logTime(sub.id, thu, 20)
            val shown = env.planning.stats.summary(thu, thu)
            assertEquals(20, shown.minutes)

            env.planner.projects.delete("p")

            // exactly what the totals showed before: the subtask's minutes stay, the earlier delete is not undone
            assertEquals(
                shown.minutesByDay,
                env.planning.stats
                    .summary(thu, thu)
                    .minutesByDay,
            )
            assertEquals(
                mapOf(sub.id to 20L),
                env.planning.stats
                    .summary(thu, thu)
                    .minutesByItem,
            )
        }

    @Test
    fun aProjectDeleteReplaysOnAnotherDevice() =
        setup {
            project("p", "a")
            val task = task("Task", "p", thu)
            Commands.addSubtask(env, task, "Sub")
            env.planner.projects.delete("p")

            val other = TestPlanner("b")
            other.planner.writer.applyRemote(env.planner.changes.all())

            listOf("project", "item", "occurrence", "field_clock").forEach { assertEquals(t.rows(it), other.rows(it), it) }
        }

    @Test
    fun renameAndRecolourAreSyncedChangesOfThoseFieldsOnly() =
        setup {
            project("p", "a")
            val before = env.planner.changes.all()

            Commands.editProject(env, "p", "  New name ", 0xFF1565C0)

            val project = assertNotNull(env.planner.projects.get("p"))
            assertEquals("New name", project.name)
            assertEquals(0xFF1565C0, project.color)
            val written = env.planner.changes.all() - before.toSet()
            assertEquals(listOf("color", "name"), written.map { it.key.field }.sorted())
            assertFailsWith<IllegalArgumentException> { Commands.editProject(env, "p", "  ", 0) }
        }

    private suspend fun Setup.order() =
        env.planner.projects
            .observeAll()
            .first()
            .map { it.id }

    @Test
    fun movingAProjectChangesOnlyItsSortKey() =
        setup {
            listOf("One", "Two", "Three").forEach { Commands.createProject(env, it) }
            val (one, two, three) = order()
            val before = env.planner.changes.all()

            Commands.moveProject(env, three, 0)

            assertEquals(listOf(three, one, two), order())
            val written = env.planner.changes.all() - before.toSet()
            assertEquals(listOf(Triple("project", three, "sortKey")), written.map { Triple(it.key.entity, it.key.entityId, it.key.field) })

            Commands.moveProject(env, three, 2)
            assertEquals(listOf(one, two, three), order())
            Commands.moveProject(env, one, 1)
            assertEquals(listOf(two, one, three), order())
            // Plan shows the same order.
            assertEquals(
                listOf(null, two, one, three),
                env.planning.backlog
                    .observeTree()
                    .first()
                    .map { it.project?.id },
            )
        }

    @Test
    fun movingBetweenEqualSortKeysRespacesEveryProject() =
        setup {
            project("a", "m")
            project("b", "m")
            project("c", "m")

            Commands.moveProject(env, "c", 1)

            assertEquals(listOf("a", "c", "b"), order())
        }
}
