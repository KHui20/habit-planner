package com.kyle.planner.importing

import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.Planning
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.setDone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 2026-12-24, the day of [TestPlanner.START_MS]. */
private val TODAY = LocalDate(2026, 12, 24)
private val YESTERDAY = LocalDate(2026, 12, 23)

private val TABLES =
    listOf(
        "project",
        "item",
        "schedule",
        "occurrence",
        "time_entry",
        "day_setting",
        "settings",
        "change_log",
        "field_clock",
        "meta",
    )

/** What an import must never touch. */
private val DAY_TABLES = listOf("schedule", "occurrence", "time_entry", "day_setting", "settings")

private fun read(json: String): ImportFile {
    val result = ImportParser.parse(json.encodeToByteArray())
    return (result as? ImportParseResult.Valid)?.file ?: error("invalid test file: $result")
}

private fun file(vararg projects: String) = read("""{"format":"planner-import","version":1,"projects":[${projects.joinToString(",")}]}""")

private fun project(
    key: String,
    name: String,
    vararg tasks: String,
) = """{"externalId":"$key","name":"$name","tasks":[${tasks.joinToString(",")}]}"""

private fun task(
    key: String,
    title: String,
    extra: String = "",
    vararg subtasks: String,
) = """{"externalId":"$key","title":"$title"${if (extra.isEmpty()) "" else ",$extra"},"subtasks":[${subtasks.joinToString(",")}]}"""

class ImportServiceTest {
    private val t = TestPlanner("a")
    private val planner get() = t.planner
    private val planning = Planning(planner)

    private fun snapshot(tables: List<String> = TABLES) = tables.associateWith { t.rows(it) }

    private suspend fun items() =
        planner.items
            .observeAll()
            .first()
            .associateBy { it.externalId ?: it.id }

    private suspend fun projects() =
        planner.projects
            .observeAll()
            .first()

    private suspend fun backlog(): List<String> =
        planning.backlog
            .observeBacklog()
            .first()
            .flatMap { group -> group.entries.map { it.item.title } }

    private suspend fun apply(f: ImportFile) = planning.importer.apply(f)

    private suspend fun id(key: String) = items().getValue(key).id

    private val first =
        file(
            project(
                "P",
                "Research",
                task("A", "Alpha", """"notes":"line1\nline2","dueDate":"2027-01-15","priority":"high""""),
                task("B", "Beta", """"done":true""", task("B1", "Beta one", "", task("B11", "Deep")), task("B2", "Beta two")),
            ),
            project("Q", "Home"),
        )

    @Test
    fun thePreviewCountsAndWritesNothing() =
        runBlocking {
            planner.projects.create(Project("own", "Own", sortKey = "V"))
            val before = snapshot()
            val preview = planning.importer.preview(first)
            assertEquals(ImportSummary(projectsAdded = 2, tasksAdded = 5), preview)
            assertEquals(before, snapshot())
        }

    @Test
    fun aFirstImportAddsTheTreeInFileOrderAfterWhatIsThere() =
        runBlocking {
            planner.projects.create(Project("own", "Own", sortKey = "z"))
            planner.items.create(Item("mine", ItemKind.TASK, "Mine", sortKey = "zz"))
            val summary = apply(first)
            assertEquals(ImportSummary(projectsAdded = 2, tasksAdded = 5), summary)

            assertEquals(listOf("Own", "Research", "Home"), projects().map { it.name })
            assertEquals(listOf(null, "P", "Q"), projects().map { it.externalId })
            val all = items()
            val research = projects()[1].id
            val a = all.getValue("A")
            assertEquals(ItemKind.TASK, a.kind)
            assertEquals("line1\nline2" to LocalDate(2027, 1, 15), a.notes to a.dueDate)
            assertEquals(3, a.priority)
            assertEquals(research to null, a.projectId to a.parentId)
            assertNull(a.doneOverride)
            assertEquals(null to all.getValue("B").id, all.getValue("B1").let { it.projectId to it.parentId })
            assertEquals(all.getValue("B1").id, all.getValue("B11").parentId)
            val order = all.values.sortedWith(compareBy({ it.sortKey }, { it.id })).map { it.externalId ?: it.id }
            assertEquals(listOf("mine", "A", "B", "B1", "B11", "B2"), order)
            assertEquals(true, all.getValue("B").doneOverride)
            assertEquals(emptyList(), t.rows("occurrence"), "done needs no occurrence")
            assertTrue("Beta" !in backlog() && "Beta one" in backlog())
        }

    @Test
    fun importingTheSameFileAgainChangesNothing() =
        runBlocking {
            apply(first)
            val before = snapshot()
            val again = apply(first)
            assertEquals(ImportSummary(unchanged = 7), again)
            assertTrue(again.changesNothing)
            assertEquals(before, snapshot())
        }

    @Test
    fun aReImportUpdatesNameTitleNotesDueDateAndDoneAddsNewRowsAndDeletesNothing() =
        runBlocking {
            apply(first)
            planner.items.update(id("A")) { it.copy(priority = 1, defaultStartTime = LocalTime(9, 0), defaultMinutes = 30) }
            // B1 moved by hand: it stays where it is
            val homeId = projects()[1].id
            planner.items.update(id("B1")) { it.copy(parentId = null, projectId = homeId) }

            val second =
                file(
                    project(
                        "P",
                        "Research 2",
                        task("A", "Alpha 2", """"notes":"new","dueDate":"2027-02-01","priority":"low","done":true"""),
                        task("B", "Beta", """"done":false""", task("B1", "Beta one"), task("B3", "Beta three")),
                        task("C", "Gamma"),
                    ),
                )
            val summary = apply(second)

            assertEquals(
                ImportSummary(projectsUpdated = 1, tasksAdded = 2, tasksUpdated = 2, unchanged = 1, markedDone = 1, reopened = 1),
                summary,
            )
            val all = items()
            assertEquals(listOf("Research 2", "Home"), projects().map { it.name }, "Q is not in the file and stays")
            val a = all.getValue("A")
            assertEquals(listOf("Alpha 2", "new", LocalDate(2027, 2, 1), true), listOf(a.title, a.notes, a.dueDate, a.doneOverride))
            assertEquals(listOf(1, LocalTime(9, 0), 30), listOf(a.priority, a.defaultStartTime, a.defaultMinutes))
            assertEquals(false, all.getValue("B").doneOverride)
            assertEquals(projects()[1].id, all.getValue("B1").projectId)
            assertNull(all.getValue("B1").parentId)
            assertEquals(all.getValue("B").id, all.getValue("B3").parentId)
            assertEquals(setOf("A", "B", "B1", "B11", "B2", "B3", "C"), all.keys, "B11 and B2 are left alone")
        }

    @Test
    fun notMentionedKeepsNotesAndDueDateWhileNullAndEmptyClearThem() =
        runBlocking {
            apply(file(project("P", "P", task("A", "A", """"notes":"n","dueDate":"2027-01-01""""))))
            apply(file(project("P", "P", task("A", "A"))))
            assertEquals("n" to LocalDate(2027, 1, 1), items().getValue("A").let { it.notes to it.dueDate })
            apply(file(project("P", "P", task("A", "A", """"notes":"","dueDate":null"""))))
            assertEquals("" to null, items().getValue("A").let { it.notes to it.dueDate })
        }

    @Test
    fun timesSchedulesTimersAndOccurrencesAreNotTouchedInEitherDirectionOfDone() =
        runBlocking {
            apply(
                file(
                    project(
                        "P",
                        "P",
                        task("open", "Ticked here"),
                        task("planned", "Planned"),
                        task("running", "Running"),
                        task("weekly", "Weekly"),
                    ),
                ),
            )
            planning.days.setStatus(id("open"), YESTERDAY, OccurrenceStatus.DONE)
            planning.backlog.addToDay(id("planned"), YESTERDAY, LocalTime(9, 0), 30)
            planning.backlog.addToDay(id("running"), TODAY)
            planning.days.startTimer(id("running"), TODAY)
            planner.schedules.create(Schedule("s", id("weekly"), Recurrence.Daily, YESTERDAY))
            planning.timeLog.logTime(id("planned"), YESTERDAY, 20)
            val days = snapshot(DAY_TABLES)

            val summary =
                apply(
                    file(
                        project(
                            "P",
                            "P",
                            task("open", "Ticked here", """"done":false"""),
                            task("planned", "Planned 2", """"done":true"""),
                            task("running", "Running", """"done":true"""),
                            task("weekly", "Weekly 2"),
                        ),
                    ),
                )

            assertEquals(2 to 1, summary.markedDone to summary.reopened)
            assertEquals(days, snapshot(DAY_TABLES))
            assertEquals(listOf("Ticked here"), backlog())
        }

    @Test
    fun theNextTickOrUntickReplacesWhatTheImportStated() =
        runBlocking {
            val env = AppEnv(planner, { TimeZone.UTC })
            val done = file(project("P", "P", task("A", "A", """"done":true""")))
            val open = file(project("P", "P", task("A", "A")))
            apply(done)
            val id = id("A")

            suspend fun isDone() =
                assertNotNull(
                    env.planning.backlog
                        .observeItem(id, TODAY)
                        .first(),
                ).done

            // unticking a task that is done only because of the import
            assertEquals(true, isDone())
            setDone(env, items().getValue("A"), TODAY, false)
            assertEquals(false, isDone())
            assertEquals(emptyList(), t.rows("occurrence"))
            // ticking it again
            setDone(env, items().getValue("A"), TODAY, true)
            assertEquals(true, isDone())
            // the file wins over that tick, without touching it
            val occurrences = t.rows("occurrence")
            assertEquals(1, apply(open).reopened)
            assertEquals(false, isDone())
            assertEquals(occurrences, t.rows("occurrence"))
            assertEquals(listOf("A"), backlog())
            // and the next tick on a day line wins over the file
            env.planning.days.setStatus(id, TODAY, OccurrenceStatus.DONE)
            assertEquals(true, isDone())
            env.planning.days.setStatus(id, TODAY, OccurrenceStatus.OPEN)
            assertEquals(false, isDone())
        }

    @Test
    fun aTaskThatWasNeverImportedGetsNoOverrideFromTicks() =
        runBlocking {
            planner.items.create(Item("x", ItemKind.TASK, "X", sortKey = "V"))
            planning.days.setStatus("x", TODAY, OccurrenceStatus.DONE)
            planning.days.setStatus("x", TODAY, OccurrenceStatus.OPEN)
            assertNull(planner.items.get("x")?.doneOverride)
            assertTrue(t.rows("change_log").none { "doneOverride" in it || "externalId" in it })
        }

    @Test
    fun rowsInTheTrashStayThereAndNothingNewGoesUnderThem() =
        runBlocking {
            apply(first)
            val home = projects().single { it.externalId == "Q" }.id
            planner.items.delete(id("B1"))
            planner.projects.delete(home)
            val trashed = t.rows("item").size
            val again =
                file(
                    project(
                        "P",
                        "Research",
                        task("A", "Alpha"),
                        task("B", "Beta", """"done":true""", task("B1", "Changed", "", task("B12", "new under trashed"))),
                    ),
                    project("Q", "Home renamed", task("N", "new in a trashed project", "", task("N1", "and below it"))),
                )

            val summary = apply(again)

            assertEquals(
                ImportSummary(unchanged = 3, trashedProjects = 1, trashedTasks = 1, skippedUnderTrash = 3),
                summary,
            )
            assertEquals(trashed, t.rows("item").size)
            assertEquals(setOf("A", "B", "B2"), items().keys)
            assertNull(planner.projects.get(home))
        }

    @Test
    fun anImportThatFailsHalfWayLeavesNothing() =
        runBlocking {
            var calls = 0
            var limit = Int.MAX_VALUE
            val failing =
                Planner(
                    t.driver,
                    TestClock(TestPlanner.START_MS),
                    { TimeZone.UTC },
                    ids = { if (++calls > limit) error("disk full") else "f-$calls" },
                    deviceIds = { "a" },
                    context = EmptyCoroutineContext,
                )
            val before = snapshot()
            limit = 30 // enough for the new rows' ids and some of the changes
            assertFailsWith<IllegalStateException> { Planning(failing).importer.apply(first) }
            assertTrue(calls > 30)
            assertEquals(before, snapshot())
        }

    @Test
    fun externalIdsStayUniquePerTypeAndACopyHasNone() =
        runBlocking {
            apply(first)
            assertFailsWith<IllegalArgumentException> {
                planner.items.create(Item("dup", ItemKind.TASK, "dup", externalId = "A"))
            }
            assertFailsWith<IllegalArgumentException> { planner.items.update(id("B")) { it.copy(externalId = "A") } }
            assertFailsWith<IllegalArgumentException> { planner.projects.create(Project("dup", "dup", externalId = "P")) }
            // a project may carry the key of a task
            planner.projects.create(Project("same", "same", externalId = "A"))

            val env = AppEnv(planner, { TimeZone.UTC })
            planning.backlog.addToDay(id("B"), TODAY)
            val line =
                planning.days
                    .day(TODAY)
                    .lines
                    .single()
            assertTrue(Commands.copyTo(env, line, LocalDate(2026, 12, 25)))
            val copy =
                planner.items
                    .observeAll()
                    .first()
                    .single { it.title == "Beta" && it.externalId == null }
            assertNull(copy.doneOverride)
        }

    @Test
    fun theImportReplicatesAsOrdinaryChanges() =
        runBlocking {
            apply(first)
            val other = TestPlanner("b")
            other.planner.writer.applyRemote(planner.changes.all())
            for (table in listOf("project", "item")) assertEquals(t.rows(table), other.rows(table))
            assertTrue(Planning(other.planner).importer.preview(first).changesNothing)
        }

    /** Kyle's converted Asana export. */
    @Test
    fun theAsanaExportImportsAndReImportsWithoutDuplicates() =
        runBlocking {
            val export = File(System.getProperty("planner.specDir")).resolveSibling("import/asana-open-tasks.json")
            val parsed = ImportParser.parse(export.readBytes())
            val asana = (parsed as ImportParseResult.Valid).file

            assertEquals(ImportSummary(projectsAdded = 25, tasksAdded = 103), planning.importer.preview(asana))
            apply(asana)
            assertEquals(25, projects().size)
            val all = items()
            assertEquals(103, all.size)
            assertEquals(6, all.values.count { it.doneOverride == true })
            assertEquals(emptyList(), t.rows("occurrence"))
            // every task hangs in a project: the top-level ones directly, subtasks through their parent
            val tree =
                planning.backlog
                    .observeTree()
                    .first()
            assertEquals(emptyList(), tree.first().roots, "nothing lands in the Inbox")
            assertEquals(97, backlog().size)

            val before = snapshot()
            assertEquals(ImportSummary(unchanged = 128), apply(asana))
            assertEquals(before, snapshot())
        }
}
