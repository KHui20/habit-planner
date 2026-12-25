@file:Suppress("MagicNumber", "LongMethod")

package com.kyle.planner.data

import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportSummary
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.PlanningStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY = 86_400_000L
private val THU = LocalDate(2026, 12, 24)

/** Tester (T-022 round 2): the stubs a purge leaves of what has logged time (D57), attacked. */
class TesterStubTest {
    private class App {
        val t = TestPlanner("a")
        val planner = t.planner
        val planning = Planning(planner)

        suspend fun task(
            id: String,
            projectId: String? = null,
            parentId: String? = null,
            externalId: String? = null,
        ) = planner.items.create(
            Item(id, ItemKind.TASK, "title $id", projectId = projectId, parentId = parentId, sortKey = "V$id", externalId = externalId),
        )

        suspend fun logged(
            id: String,
            minutes: Int = 10,
        ) {
            planning.backlog.addToDay(id, THU)
            planning.timeLog.logTime(id, THU, minutes)
        }

        suspend fun purgeAfterAMonth(): PurgeResult {
            t.clock.nowMs += 31 * DAY
            return planner.trash.purge()
        }

        /** Every row that says anything about [ids]: what a stub consists of. */
        fun rowsOf(vararg ids: String): List<String> {
            val queries = planner.db
            return ids.flatMap { id ->
                listOf(
                    "item=" + queries.itemQueries.selectById(id).executeAsOneOrNull(),
                    "project=" + queries.projectQueries.selectById(id).executeAsOneOrNull(),
                    "occurrences=" + queries.occurrenceQueries.selectIdsOfItem(id).executeAsList(),
                    "schedules=" + queries.scheduleQueries.selectIdsOfItem(id).executeAsList(),
                    "item clocks=" + queries.fieldClockQueries.selectForEntity("item", id).executeAsList(),
                    "project clocks=" + queries.fieldClockQueries.selectForEntity("project", id).executeAsList(),
                )
            } +
                queries.changeLogQueries
                    .selectAll()
                    .executeAsList()
                    .filter { row -> ids.any { row.entity_id == it || row.entity_id.startsWith("$it:") } }
                    .map { "log=$it" }
        }

        suspend fun trashed(): Set<String> =
            planner.trash
                .index()
                .groups()
                .flatMap { it.members }
                .mapTo(HashSet()) { it.ref.id }

        suspend fun liveItems() = planner.items.observeAll().first()

        suspend fun minutesByTitle(): List<Pair<String?, Long>> {
            val titles = planner.items.observeTitles().first()
            return planning.stats
                .summary(THU.plus(-60, DateTimeUnit.DAY), THU.plus(200, DateTimeUnit.DAY))
                .minutesByItem
                .map { (id, minutes) -> titles[id] to minutes }
                .sortedBy { it.toString() }
        }
    }

    private fun app(block: suspend App.() -> Unit) = runBlocking<Unit> { App().block() }

    private val file =
        ImportFile(
            listOf(
                ImportProject(
                    "P",
                    "Project",
                    notes = "secret project notes",
                    tasks =
                        listOf(
                            ImportTask(
                                "A",
                                "Alpha",
                                notes = "secret",
                                done = true,
                                subtasks = listOf(ImportTask("B", "Beta", priority = 2)),
                            ),
                            ImportTask("C", "Gamma"),
                        ),
                ),
            ),
        )

    private suspend fun App.idOf(externalId: String) = liveItems().single { it.externalId == externalId }.id

    @Test
    fun theSameFileAfterAPurgeCountsAsBrandNewAndLeavesEveryStubAlone() =
        app {
            planning.importer.apply(file)
            val project =
                planner.projects
                    .observeAll()
                    .first()
                    .single()
                    .id
            val (a, b, c) = listOf(idOf("A"), idOf("B"), idOf("C"))
            logged(b, 7)
            planner.projects.delete(project)
            val purged = purgeAfterAMonth()
            assertEquals(setOf(a, b), purged.stubbedItems, "B has time, A holds it")
            assertEquals(setOf(c), purged.items)
            assertEquals(setOf(project), purged.stubbedProjects)
            val stubs = rowsOf(a, b, project)
            assertFalse(stubs.any { "secret" in it }, "$stubs")

            val summary = planning.importer.preview(file)
            // exactly what the same file says on a phone that never had it
            assertEquals(App().planning.importer.preview(file), summary)
            assertEquals(1, summary.projectsAdded)
            assertEquals(3, summary.tasksAdded)
            assertEquals(ImportSummary(projectsAdded = 1, tasksAdded = 3, dayTicks = summary.dayTicks), summary)
            assertEquals(summary, planning.importer.apply(file))
            assertTrue(planning.importer.apply(file).changesNothing)

            assertEquals(stubs, rowsOf(a, b, project), "the import touched a stub")
            assertEquals(listOf("A", "B", "C"), liveItems().map { it.externalId }.sortedBy { it })
            assertTrue(liveItems().none { it.id in setOf(a, b) || it.parentId in setOf(a, b) || it.projectId == project })
            assertEquals(listOf<Pair<String?, Long>>("Beta" to 7L), minutesByTitle(), "the old minutes keep their name")

            // the new copy has no time: deleting and purging it leaves nothing, and still does not touch the stubs
            planner.projects.delete(
                planner.projects
                    .observeAll()
                    .first()
                    .single()
                    .id,
            )
            val again = purgeAfterAMonth()
            assertEquals(3, again.items.size)
            assertEquals(emptySet(), again.stubbedItems + again.stubbedProjects)
            assertEquals(stubs, rowsOf(a, b, project))
        }

    @Test
    fun aReImportUnderALiveProjectAddsTheErasedSubtaskAnewAndLeavesItsStub() =
        app {
            planning.importer.apply(file)
            val b = idOf("B")
            logged(b)
            planner.items.delete(b)
            assertEquals(setOf(b), purgeAfterAMonth().stubbedItems)
            val stub = rowsOf(b)

            val summary = planning.importer.preview(file)
            assertEquals(0, summary.projectsAdded + summary.projectsRestored + summary.tasksRestored)
            assertEquals(1, summary.tasksAdded)
            planning.importer.apply(file)
            assertEquals(stub, rowsOf(b))
            val anew = liveItems().single { it.externalId == "B" }
            assertEquals(idOf("A"), anew.parentId)
            assertTrue(anew.id != b)
        }

    @Test
    fun restoringATrashedProjectByImportOrByHandNeverBringsItsStubBack() =
        app {
            planning.importer.apply(file)
            val project =
                planner.projects
                    .observeAll()
                    .first()
                    .single()
                    .id
            val c = idOf("C")
            val a = idOf("A")
            logged(c)
            planner.items.delete(c)
            assertEquals(setOf(c), purgeAfterAMonth().stubbedItems)
            val stub = rowsOf(c)

            // rename and reorder around it
            planner.projects.update(project) { it.copy(name = "Renamed", sortKey = "Z") }
            assertEquals(2, planner.projects.contents(project).tasks, "A and B, not the stub")
            assertEquals(stub, rowsOf(c))

            planner.projects.delete(project)
            assertFalse(c in trashed())
            assertEquals(RestoreResult.Gone, planner.trash.restore(TrashRef(c)))
            val restored = planner.trash.restore(TrashRef(project, true)) as RestoreResult.Restored
            assertEquals(3, restored.rows, "project, A, B")
            assertNull(planner.items.get(c))
            assertEquals(stub, rowsOf(c))

            planner.projects.delete(project)
            val summary = planning.importer.apply(file)
            assertEquals(1, summary.projectsRestored)
            assertEquals(2, summary.tasksRestored)
            assertEquals(1, summary.tasksAdded, "C is added anew")
            assertEquals(stub, rowsOf(c))
            assertNull(planner.items.get(c))
            assertEquals(project, liveItems().single { it.externalId == "C" }.projectId)

            // the project goes for good: it becomes a stub under its latest name, and the old stub is left alone
            planner.projects.delete(project)
            val purged = purgeAfterAMonth()
            assertEquals(setOf(project), purged.stubbedProjects)
            assertEquals(emptySet(), purged.stubbedItems)
            assertTrue(a in purged.items && c !in purged.items)
            assertEquals(stub, rowsOf(c))
            val row =
                planner.db.projectQueries
                    .selectById(project)
                    .executeAsOne()
            assertEquals("Project", row.name, "the import put the file's name back before the delete")
            assertNull(row.notes)
            assertNull(row.external_id)
            assertNull(planner.projects.get(project))
            assertEquals(RestoreResult.Gone, planner.trash.restore(TrashRef(project, true)))
            assertEquals(emptyList(), planner.trash.index().groups())
            assertEquals(1, planning.importer.preview(file).projectsAdded)
        }

    @Test
    fun aChildCutToAStubStaysOutWhenItsLaterDeletedParentIsRestored() =
        app {
            planner.projects.create(Project("p", "P", sortKey = "V"))
            task("parent", "p")
            task("old", parentId = "parent")
            task("new", parentId = "parent")
            logged("old")
            planner.items.delete("old")
            t.clock.nowMs += 20 * DAY
            planner.items.delete("parent")
            t.clock.nowMs += 10 * DAY

            val purged = planner.trash.purge()
            assertEquals(setOf("old"), purged.stubbedItems)
            assertEquals(emptySet(), purged.items + purged.projects + purged.stubbedProjects)
            val stub = rowsOf("old")
            assertEquals(setOf("parent", "new"), trashed())

            val restored = planner.trash.restore(TrashRef("parent")) as RestoreResult.Restored
            assertEquals(2, restored.rows)
            assertEquals(setOf("parent", "new"), liveItems().mapTo(HashSet()) { it.id })
            assertEquals(1, planner.items.descendantCount("parent"))
            assertEquals(stub, rowsOf("old"))

            // the parent goes again and is old: now it is kept for the stub's sake, without time of its own
            planner.items.delete("parent")
            val second = purgeAfterAMonth()
            assertEquals(setOf("parent"), second.stubbedItems)
            assertEquals(setOf("new"), second.items)
            assertEquals(stub, rowsOf("old"))
            assertEquals(
                "parent",
                planner.db.itemQueries
                    .selectById("old")
                    .executeAsOne()
                    .parent_id,
            )
        }

    @Test
    fun aTimeEntryThatWasItselfDeletedDoesNotKeepTheName() =
        app {
            task("undone")
            task("kept")
            logged("undone")
            logged("kept")
            val entry =
                planner.timeEntries
                    .observeAll()
                    .first()
                    .single { it.occurrenceId.startsWith("undone:") }
            planner.timeEntries.delete(entry.id)
            planner.items.delete("undone")
            planner.items.delete("kept")
            val purged = purgeAfterAMonth()
            assertEquals(setOf("undone"), purged.items)
            assertEquals(setOf("kept"), purged.stubbedItems)
            assertEquals(listOf<Pair<String?, Long>>("title kept" to 10L), minutesByTitle())
        }

    @Test
    fun linesMovedAndATimerAcrossDaysLeaveNothingButTheMinutesUnderTheName() =
        app {
            val friday = THU.plus(1, DateTimeUnit.DAY)
            task("x")
            planning.backlog.addToDay("x", THU, LocalTime(23, 0), 60)
            planning.days.startTimer("x", THU)
            t.clock.nowMs += 5 * 3_600_000L // past midnight and the 02:00 day start
            planner.timeEntries
                .observeRunning()
                .first()
                .forEach { planning.days.stopTimer(it.id) }
            planning.days.moveToDate("x", THU, friday)
            planner.items.delete("x")
            val minutes = minutesByTitle()
            assertEquals(listOf<Pair<String?, Long>>("title x" to 300L), minutes)

            assertEquals(setOf("x"), purgeAfterAMonth().stubbedItems)
            val stub = rowsOf("x")
            assertEquals(minutes, minutesByTitle())
            val deleted = PlanningStore(planner).loadDeleted(THU, friday)
            assertEquals(emptyList(), deleted.data.items)
            assertEquals(emptyList(), deleted.data.occurrences)
            assertEquals(emptyList(), deleted.data.schedules)
            assertFalse(planning.days.undoMoveOrFalse("x", THU))
            assertEquals(emptyList(), planning.copy.copyDay(THU, friday))
            assertEquals(emptyList(), planning.copy.copyWeek(THU, THU.plus(7, DateTimeUnit.DAY)))
            assertFails { planning.backlog.addToDay("x", friday) }
            assertEquals(stub, rowsOf("x"))
            assertNotNull(
                planner.db.itemQueries
                    .selectById("x")
                    .executeAsOneOrNull(),
            )
        }

    private suspend fun com.kyle.planner.planning.DayService.undoMoveOrFalse(
        id: String,
        date: LocalDate,
    ): Boolean = runCatching { undoMove(id, date) }.getOrDefault(false)
}
