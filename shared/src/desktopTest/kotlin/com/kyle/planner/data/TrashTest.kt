@file:Suppress("TooManyFunctions", "LargeClass")

package com.kyle.planner.data

import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.TimeEntry
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY_MS = 86_400_000L

/** T-022: what Restore brings back and what the 30-day purge erases (test clock: Thursday 2026-12-24). */
class TrashTest {
    private val thu = LocalDate(2026, 12, 24)
    private val none = PurgeResult()

    private class Setup {
        val t = TestPlanner("d")
        val env = AppEnv(t.planner)
        val trash = env.planner.trash

        suspend fun task(
            title: String,
            project: String? = null,
            date: LocalDate? = null,
        ): Item =
            Commands.quickAdd(
                env,
                QuickAddDraft(title = title, projectId = project, placeOnDay = date != null),
                date ?: LocalDate(2026, 12, 24),
            )

        suspend fun habit(
            title: String,
            project: String? = null,
        ): Item =
            Commands.quickAdd(
                env,
                QuickAddDraft(title = title, kind = ItemKind.HABIT, projectId = project, repeat = RepeatDraft(RepeatKind.DAILY)),
                LocalDate(2026, 12, 24),
            )

        suspend fun sub(
            parent: Item,
            title: String,
        ) = Commands.addSubtask(env, parent, title)

        suspend fun project(id: String) = env.planner.projects.create(Project(id, id.uppercase()))

        fun later(days: Int) {
            t.clock.nowMs += days * DAY_MS
        }

        fun sql(statement: String) {
            t.driver.execute(null, statement, 0)
        }

        fun itemIds() =
            t.planner.db.itemQueries
                .selectAll()
                .executeAsList()
                .map { it.id }
                .toSet()

        fun everything() = TABLES.associateWith(t::rows)

        /** Everything a purge must never leave behind. */
        fun assertNoOrphans(erased: PurgeResult) {
            val ids = itemIds()
            val projects =
                t.planner.db.projectQueries
                    .selectAll()
                    .executeAsList()
                    .map { it.id }
            t.planner.db.itemQueries
                .selectAll()
                .executeAsList()
                .forEach { row ->
                    row.parent_id?.let { assertTrue(it in ids, "${row.id} lost its parent $it") }
                    row.project_id?.let { assertTrue(it in projects, "${row.id} lost its project $it") }
                }
            t.rows("occurrence").forEach { row -> assertTrue(row.any { it in ids }, "occurrence without item: $row") }
            val gone = erased.items + erased.projects + erased.occurrences + erased.schedules
            for (table in listOf("change_log", "field_clock")) {
                t.rows(table).forEach { row -> assertTrue(row.none { it in gone }, "$table still has $row") }
            }
        }
    }

    private fun setup(block: suspend Setup.() -> Unit) = runTest { Setup().block() }

    // ---------------- age ----------------

    @Test
    fun aRowGoesExactlyThirtyDaysAfterItsDelete() =
        setup {
            val task = task("Task", date = thu)
            env.planner.items.delete(task.id)
            t.clock.nowMs += TRASH_DAYS * DAY_MS - 1

            assertEquals(none, trash.purge())
            assertTrue(task.id in itemIds())

            t.clock.nowMs += 1
            val erased = trash.purge()

            assertEquals(setOf(task.id), erased.items)
            assertEquals(setOf(OccurrenceId.of(task.id, thu)), erased.occurrences)
            assertEquals(emptySet(), itemIds())
            assertNoOrphans(erased)
        }

    @Test
    fun aRestoredRowIsNotPurgedOnItsOldClockAndALaterDeleteCountsAnew() =
        setup {
            val task = task("Task")
            env.planner.items.delete(task.id)
            later(20)
            trash.restore(TrashRef(task.id))
            later(20)
            assertEquals(none, trash.purge())

            env.planner.items.delete(task.id)
            later(29)
            assertEquals(none, trash.purge())
            later(1)
            assertEquals(setOf(task.id), trash.purge().items)
        }

    @Test
    fun deletingAnAlreadyDeletedRowKeepsItsClock() =
        setup {
            val task = task("Task")
            env.planner.items.delete(task.id)
            later(30)
            env.planner.items.delete(task.id)

            assertEquals(setOf(task.id), trash.purge().items)
        }

    @Test
    fun aMissingBrokenOrImplausibleDeleteTimeKeepsTheRow() =
        setup {
            val tasks = listOf("none", "garbage", "epoch", "future", "false").associateWith { task(it) }
            tasks.values.forEach { env.planner.items.delete(it.id) }

            fun clockOf(
                name: String,
                set: String,
            ) = sql("UPDATE field_clock SET $set WHERE entity = 'item' AND entity_id = '${tasks.getValue(name).id}' AND field = 'deleted'")

            sql("DELETE FROM field_clock WHERE entity_id = '${tasks.getValue("none").id}' AND field = 'deleted'")
            clockOf("garbage", "hlc = 'yesterday'")
            clockOf("epoch", "hlc = '000000000000000-00000-d'")
            clockOf("future", "hlc = '${Hlc(t.clock.nowMs + 400 * DAY_MS, 0, "d").encode()}'")
            clockOf("false", "value_json = 'false'")
            later(60)
            val before = everything()

            assertEquals(none, trash.purge())
            assertEquals(before, everything())
        }

    @Test
    fun aClockAYearPastTheLastWriteErasesNothing() =
        setup {
            val task = task("Task")
            env.planner.items.delete(task.id)
            later(400)

            assertEquals(none, trash.purge())
            assertTrue(task.id in itemIds())

            // any write brings the stored clock up to date, and the purge runs again
            task("Other")
            assertEquals(setOf(task.id), trash.purge().items)
        }

    // ---------------- what stays ----------------

    @Test
    fun nothingIsErasedWhileAnotherDeviceIsKnown() =
        setup {
            val task = task("Task")
            env.planner.items.delete(task.id)
            later(40)
            t.planner.db.metaQueries
                .upsertCursor("phone", 0)
            assertEquals(none, trash.purge())
            sql("DELETE FROM peer_cursor")

            val remote = Hlc(t.clock.nowMs, 0, "phone")
            t.planner.writer.applyRemote(listOf(Change("r1", "phone", remote, FieldKey("item", "x", "title"), JsonPrimitive("x"))))

            assertEquals(none, trash.purge())
            assertTrue(task.id in itemIds())
        }

    @Test
    fun aRowWithARunningTimerStays() =
        setup {
            val task = task("Task", date = thu)
            env.planner.items.delete(task.id)
            env.planner.timeEntries.create(TimeEntry("stray", OccurrenceId.of(task.id, thu), t.clock.now(), null))
            later(40)

            assertEquals(none, trash.purge())
        }

    @Test
    fun aParentStaysWhileAChildStaysAndAProjectWhileAnyItemStays() =
        setup {
            project("p")
            val parent = task("Parent", "p")
            val child = sub(parent, "Child")
            val grandchild = sub(child, "Grandchild")
            val other = task("Other", "p")
            env.planner.projects.delete("p")
            // the grandchild's delete time is unknown, so it stays, and everything above it
            sql("DELETE FROM field_clock WHERE entity_id = '${grandchild.id}' AND field = 'deleted'")
            later(40)

            val erased = trash.purge()

            assertEquals(setOf(other.id), erased.items)
            assertEquals(emptySet(), erased.projects)
            assertEquals(setOf(parent.id, child.id, grandchild.id), itemIds())
            assertNoOrphans(erased)
        }

    @Test
    fun aLiveItemKeepsItsDeletedProjectAndParent() =
        setup {
            project("p")
            val parent = task("Parent", "p")
            val child = sub(parent, "Child")
            env.planner.projects.delete("p")
            // as a partial import can leave it: the child is live again, its parent and project are not
            env.planner.items.update(child.id) { it.copy(deleted = false) }
            later(40)

            val erased = trash.purge()

            assertEquals(none, erased)
            assertNoOrphans(erased)
        }

    // ---------------- what goes with it ----------------

    @Test
    fun theSubtreeGoesWithItsLinesRulesAndLogAndNothingElseChanges() =
        setup {
            project("p")
            val habit = habit("Habit", "p")
            val task = task("Task", "p", thu)
            val sub = sub(task, "Sub")
            env.planning.backlog.addToDay(sub.id, thu)
            env.planning.days.setStatus(habit.id, thu, com.kyle.planner.domain.OccurrenceStatus.DONE)
            val kept = task("Kept", date = thu)
            env.planner.projects.delete("p")
            later(30)
            val keptRows = { TABLES.associateWith { table -> t.rows(table).filter { row -> kept.id in row.joinToString() } } }
            val before = keptRows()
            val entries = t.rows("time_entry")

            val erased = trash.purge()

            assertEquals(setOf(habit.id, task.id, sub.id), erased.items)
            assertEquals(setOf("p"), erased.projects)
            assertEquals(1, erased.schedules.size)
            assertEquals(3, erased.occurrences.size)
            assertEquals(setOf(kept.id), itemIds())
            assertEquals(before, keptRows())
            assertEquals(entries, t.rows("time_entry"))
            assertNoOrphans(erased)

            val after = everything()
            assertEquals(none, trash.purge(), "a second run does nothing")
            assertEquals(after, everything())
        }

    @Test
    fun loggedMinutesAreTheSameBeforeAndAfterTheDeleteAndThePurge() =
        setup {
            project("p")
            val inProject = task("In project", "p", thu)
            val single = task("Single", date = thu)
            val sub = sub(single, "Sub")
            env.planning.backlog.addToDay(sub.id, thu)
            val habit = habit("Habit")
            listOf(inProject to 11, single to 7, sub to 5, habit to 3).forEach { (item, minutes) ->
                env.planning.timeLog.logTime(item.id, thu, minutes)
            }

            suspend fun totals() =
                env.planning.stats
                    .summary(thu, thu)
                    .let { Triple(it.minutes, it.minutesByDay, it.minutesByItem) }
            val before = totals()
            assertEquals(26, before.first)

            env.planner.projects.delete("p")
            env.planner.items.delete(single.id)
            env.planner.items.delete(habit.id)
            assertEquals(before, totals(), "D45: deleting keeps the minutes")

            later(30)
            val purged = trash.purge()
            assertEquals(4, purged.stubbedItems.size, "D57: all of them have logged time")
            assertEquals(none.items, purged.items)
            assertEquals(before, totals())
        }

    // ---------------- stubs (D57) ----------------

    @Test
    fun anItemWithLoggedTimeKeepsNameKindProjectAndParentAndNothingElse() =
        setup {
            env.planner.projects.create(Project("p", "Project", color = 7, sortKey = "c", externalId = "P1", notes = "n"))
            val parent = task("Parent", "p")
            val child = sub(parent, "Child")
            val untimed = task("Untimed", "p", thu)
            env.planner.items.update(parent.id) {
                it.copy(notes = "private", priority = 2, dueDate = thu, externalId = "T1", defaultMinutes = 30)
            }
            env.planner.items.update(child.id) { it.copy(notes = "private too", externalId = "T2", targetMinutes = 9) }
            env.planning.backlog.addToDay(child.id, thu)
            env.planning.timeLog.logTime(child.id, thu, 8)
            env.planner.projects.delete("p")
            later(30)
            val entries = t.rows("time_entry")

            val erased = trash.purge()

            assertEquals(setOf(untimed.id), erased.items)
            assertEquals(setOf(parent.id, child.id), erased.stubbedItems, "the parent is kept for its name")
            assertEquals(setOf("p"), erased.stubbedProjects)
            assertEquals(entries, t.rows("time_entry"))
            assertEquals(
                setOf(
                    Item(parent.id, ItemKind.TASK, "Parent", projectId = "p", deleted = true),
                    Item(child.id, ItemKind.TASK, "Child", projectId = child.projectId, parentId = parent.id, deleted = true),
                ),
                t.planner.db.itemQueries
                    .selectAll()
                    .executeAsList()
                    .map { it.toDomain() }
                    .toSet(),
            )
            assertEquals(
                listOf(Project("p", "Project", deleted = true)),
                t.planner.db.projectQueries
                    .selectAll()
                    .executeAsList()
                    .map { it.toDomain() },
            )
            assertEquals(emptyList(), t.rows("occurrence"))
            val kept = setOf(parent.id, child.id, "p")
            assertTrue(t.rows("change_log").none { row -> row.any { it in kept } }, "the history held what was scrubbed")
            assertEquals(
                listOf("deleted", "deleted", "deleted", "erased", "erased", "erased"),
                t.planner.db.fieldClockQueries
                    .let { q -> kept.flatMap { q.selectForEntity(if (it == "p") "project" else "item", it).executeAsList() } }
                    .map { it.field_ }
                    .sorted(),
            )
            assertNoOrphans(erased)

            val after = everything()
            later(60)
            assertEquals(none, trash.purge(), "a later start does nothing more")
            assertEquals(after, everything())
        }

    @Test
    fun aStubIsNotInTheTrashCannotBeRestoredAndIsStillNamed() =
        setup {
            project("p")
            val task = task("Task", "p", thu)
            env.planning.timeLog.logTime(task.id, thu, 5)
            env.planner.projects.delete("p")
            later(30)
            trash.purge()
            val after = everything()

            assertEquals(emptyList(), trash.index().groups())
            assertNull(trash.index().rootOf(TrashRef(task.id)))
            assertEquals(RestoreResult.Gone, trash.restore(TrashRef(task.id)))
            assertEquals(RestoreResult.Gone, trash.restore(TrashRef("p", true)))
            assertEquals(after, everything())
            assertNull(env.planner.items.get(task.id))
            assertEquals(
                "Task",
                env.planner.items
                    .observeTitles()
                    .first()[task.id],
            )
        }

    @Test
    fun aLiveParentOfAStubBecomesAStubOnlyOnceItIsDeletedAndOld() =
        setup {
            project("p")
            val parent = task("Parent", "p")
            val child = sub(parent, "Child")
            env.planning.timeLog.logTime(child.id, thu, 5)
            env.planner.items.delete(child.id)
            later(30)

            assertEquals(setOf(child.id), trash.purge().stubbedItems)
            assertNotNull(env.planner.items.get(parent.id))
            assertNotNull(env.planner.projects.get("p"))

            env.planner.projects.delete("p")
            later(29)
            assertEquals(none, trash.purge())
            later(1)
            val erased = trash.purge()

            assertEquals(setOf(parent.id), erased.stubbedItems)
            assertEquals(setOf("p"), erased.stubbedProjects)
            assertEquals(setOf(parent.id, child.id), itemIds())
            assertNoOrphans(erased)
        }

    @Test
    fun anImportWithTheExternalIdOfAStubAddsANewRowAndLeavesTheStub() =
        setup {
            val file =
                ImportFile(listOf(ImportProject("P1", "Project", tasks = listOf(ImportTask("T1", "Task")))))
            env.planning.importer.apply(file)
            val project =
                env.planner.projects
                    .observeAll()
                    .first()
                    .single()
            val old =
                env.planner.items
                    .observeAll()
                    .first()
                    .single()
            env.planning.timeLog.logTime(old.id, thu, 5)
            env.planner.projects.delete(project.id)
            later(30)
            trash.purge()
            val stub =
                t.planner.db.itemQueries
                    .selectById(old.id)
                    .executeAsOne()

            val summary = env.planning.importer.preview(file)
            assertEquals(summary, env.planning.importer.apply(file))

            assertEquals(1, summary.projectsAdded)
            assertEquals(1, summary.tasksAdded)
            assertEquals(0, summary.projectsRestored + summary.tasksRestored + summary.unchanged)
            val new =
                env.planner.items
                    .observeAll()
                    .first()
                    .single()
            assertTrue(new.id != old.id)
            assertEquals(
                stub,
                t.planner.db.itemQueries
                    .selectById(old.id)
                    .executeAsOne(),
            )
        }

    @Test
    fun aFailureRollsTheWholePurgeBack() =
        setup {
            project("p")
            task("Task", "p", thu)
            env.planner.projects.delete("p")
            later(30)
            sql("CREATE TRIGGER boom BEFORE DELETE ON project BEGIN SELECT RAISE(ABORT, 'boom'); END")
            val before = everything()

            assertFails { trash.purge() }

            assertEquals(before, everything())
        }

    // ---------------- restore ----------------

    @Test
    fun restoreBringsBackTheIdenticalTree() =
        setup {
            val task = task("Task", date = thu)
            val sub = sub(task, "Sub")
            sub(sub, "SubSub")
            env.planning.timeLog.logTime(task.id, thu, 4)
            val items = t.rows("item")
            val occurrences = t.rows("occurrence")
            env.planner.items.delete(task.id)

            val result = trash.restore(TrashRef(task.id))

            assertEquals(RestoreResult.Restored(TrashRef(task.id), "Task", 3), result)
            assertEquals(items, t.rows("item"))
            assertEquals(occurrences, t.rows("occurrence"))
            assertEquals(RestoreResult.Gone, trash.restore(TrashRef(task.id)))
        }

    @Test
    fun restoringFromASubtaskBringsBackWhatWentWithIt() =
        setup {
            val task = task("Task")
            val sub = sub(task, "Sub")
            env.planner.items.delete(task.id)

            assertEquals(RestoreResult.Restored(TrashRef(task.id), "Task", 2), trash.restore(TrashRef(sub.id)))
        }

    @Test
    fun aSubtaskDeletedEarlierIsItsOwnGroupAndWaitsForItsParent() =
        setup {
            val task = task("Task")
            val early = sub(task, "Early")
            val late = sub(task, "Late")
            env.planner.items.delete(early.id)
            env.planner.items.delete(task.id)

            val groups = trash.index().groups()

            assertEquals(listOf(task.id, early.id), groups.map { it.root.id })
            assertEquals(listOf(task.id, late.id), groups.first().members.map { it.ref.id })
            assertEquals(listOf(0, 1), groups.first().members.map { it.depth })
            assertEquals("Task", groups.last().blockedByTitle)
            assertEquals(RestoreResult.Blocked("Task"), trash.restore(TrashRef(early.id)))

            trash.restore(TrashRef(task.id))
            assertNull(env.planner.items.get(early.id))
            assertNotNull(env.planner.items.get(late.id))
            trash.restore(TrashRef(early.id))
            assertNotNull(env.planner.items.get(early.id))
        }

    @Test
    fun restoringAProjectBringsBackWhatItsDeleteTookAndNoMore() =
        setup {
            project("p")
            val gone = task("Gone before", "p")
            val task = task("Task", "p")
            val sub = sub(task, "Sub")
            val habit = habit("Habit", "p")
            env.planner.items.delete(gone.id)
            val items = t.rows("item")
            env.planner.projects.delete("p")
            assertEquals(
                "P",
                trash
                    .index()
                    .groups()
                    .first { it.root.id == gone.id }
                    .blockedByTitle,
            )

            val result = trash.restore(TrashRef("p", true))

            assertEquals(RestoreResult.Restored(TrashRef("p", true), "P", 4), result)
            assertEquals(items, t.rows("item"))
            assertNotNull(env.planner.projects.get("p"))
            listOf(task, sub, habit).forEach { assertNotNull(env.planner.items.get(it.id), it.title) }
            assertNull(env.planner.items.get(gone.id))
        }

    @Test
    fun aSubtaskWithItsOwnProjectIsDeletedAfterItsParentAndRestoredWithIt() =
        setup {
            project("p")
            val parent = task("Parent", "p")
            val child = sub(parent, "Child")
            // the child sorts first and names the project itself
            env.planner.items.update(child.id) { it.copy(projectId = "p", sortKey = "") }
            env.planner.items.update(parent.id) { it.copy(sortKey = "z") }
            env.planner.projects.delete("p")

            assertEquals(listOf(TrashRef("p", true)), trash.index().groups().map { it.root })
            trash.restore(TrashRef("p", true))
            env.planner.items.delete(parent.id)
            assertEquals(
                listOf(parent.id, child.id),
                trash
                    .index()
                    .groups()
                    .single()
                    .members
                    .map { it.ref.id },
            )
        }

    @Test
    fun aPartlyRestoredSubtreeLeavesTheRestAsGroupsOfTheirOwn() =
        setup {
            project("p")
            val first = task("First", "p")
            val second = task("Second", "p")
            val secondSub = sub(second, "Second sub")
            env.planner.projects.delete("p")
            // as an import restores only what it names (D48)
            env.planner.projects.update("p") { it.copy(deleted = false) }
            env.planner.items.update(first.id) { it.copy(deleted = false) }

            val left = trash.index().groups().single()
            assertEquals(second.id, left.root.id)
            assertNull(left.blockedBy)

            // a second project delete does not take the left-behind rows into its group
            env.planner.projects.delete("p")
            val groups = trash.index().groups()
            assertEquals(listOf("p", second.id), groups.map { it.root.id })
            assertEquals(listOf("p", first.id), groups.first().members.map { it.ref.id })
            assertEquals("P", groups.last().blockedByTitle)

            trash.restore(TrashRef("p", true))
            trash.restore(TrashRef(second.id))
            listOf(first, second, secondSub).forEach { assertNotNull(env.planner.items.get(it.id), it.title) }
        }

    private companion object {
        val TABLES = listOf("item", "project", "occurrence", "schedule", "time_entry", "change_log", "field_clock")
    }
}
