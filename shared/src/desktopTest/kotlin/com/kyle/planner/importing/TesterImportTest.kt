@file:Suppress(
    "MaxLineLength",
    "LargeClass",
    "LongMethod",
    "FunctionNaming",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
    "NestedBlockDepth",
    "SwallowedException",
    "TooGenericExceptionCaught",
)

package com.kyle.planner.importing

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.PlanningStore
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private typealias Row = Map<String, String?>
private typealias Table = Map<String, Row>
private typealias Db = Map<String, Table>

private val DATA = listOf("project", "item", "schedule", "occurrence", "time_entry", "day_setting", "settings")
private val EVERYTHING = DATA + listOf("change_log", "field_clock", "peer_cursor")

private fun SqlDriver.table(name: String): Table {
    val columns =
        executeQuery(null, "SELECT name FROM pragma_table_info('$name') ORDER BY cid", { c ->
            val out = mutableListOf<String>()
            while (c.next().value) out += c.getString(0)!!
            QueryResult.Value(out)
        }, 0).value
    return executeQuery(null, "SELECT ${columns.joinToString()} FROM $name ORDER BY rowid", { c ->
        val out = linkedMapOf<String, Row>()
        var n = 0
        while (c.next().value) {
            val row = columns.indices.associate { columns[it] to c.getString(it) }
            out[row["id"] ?: "row${n++}"] = row
        }
        QueryResult.Value(out)
    }, 0).value
}

private fun SqlDriver.db(tables: List<String> = EVERYTHING): Db = tables.associateWith { table(it) }

/** "Done" as the app means it, worked out from raw rows. */
private fun effectivelyDone(db: Db): Set<String> {
    val done =
        db
            .getValue("occurrence")
            .values
            .filter { it["status"] == "DONE" && it["deleted"] == "0" }
            .mapTo(HashSet()) { it.getValue("item_id")!! }
    db.getValue("item").values.forEach {
        when (it["done_override"]) {
            "1" -> done += it.getValue("id")!!
            "0" -> done -= it.getValue("id")!!
        }
    }
    return done
}

private fun repeats(
    db: Db,
    itemId: String,
) = db.getValue("schedule").values.any { it["item_id"] == itemId && it["deleted"] == "0" }

/** The time entries that count in Stats / the item page totals. */
private fun counted(planner: Planner): Set<String> = PlanningStore(planner).loadAll().timeEntries.mapTo(HashSet()) { it.id }

private fun flatten(tasks: List<ImportTask>): List<ImportTask> = tasks.flatMap { listOf(it) + flatten(it.subtasks) }

/** A random app history and random import files over a small pool of external ids, so that they collide often. */
private class World(
    seed: Long,
    val t: TestPlanner = TestPlanner("a"),
) {
    val random = Random(seed)
    val planner = t.planner
    val planning = Planning(planner)
    private var counter = 0

    /** Items put in the trash by deleting their project, and not taken out again: the oracle for D29 kept time. */
    val keptByProject = HashSet<String>()

    private fun items() = t.driver.table("item")

    private fun liveItems() = items().values.filter { it["deleted"] == "0" }

    private fun liveProjects() =
        t.driver
            .table("project")
            .values
            .filter { it["deleted"] == "0" }

    private fun <T> Collection<T>.pick(): T? = if (isEmpty()) null else elementAt(random.nextInt(size))

    private fun freeExternalId(
        table: String,
        prefix: String,
        size: Int,
    ): String? {
        if (random.nextInt(4) == 0) return null
        val used =
            t.driver
                .table(table)
                .values
                .mapNotNull { it["external_id"] }
                .toSet()
        return (0 until size).map { "$prefix$it" }.filterNot { it in used }.pick()
    }

    suspend fun step() {
        val choice = random.nextInt(21)
        try {
            when (choice) {
                0 ->
                    planner.projects.create(
                        Project(
                            "wp${++counter}",
                            "Project $counter",
                            sortKey = "V$counter",
                            externalId = freeExternalId("project", "P", 5),
                        ),
                    )
                1, 2, 3 -> {
                    val parent = if (random.nextBoolean()) liveItems().filter { it["kind"] == "TASK" }.pick()?.get("id") else null
                    val project = if (parent == null) liveProjects().pick()?.get("id") else null
                    val kind = if (random.nextInt(6) == 0) ItemKind.HABIT else ItemKind.TASK
                    planner.items.create(
                        Item(
                            "wi${++counter}",
                            kind,
                            "Item $counter",
                            projectId = project,
                            parentId = parent,
                            sortKey = "V$counter",
                            externalId = freeExternalId("item", "T", 16),
                        ),
                    )
                }
                4, 5, 6 -> liveItems().pick()?.let { planning.backlog.addToDay(it["id"]!!, day(random.nextInt(-6, 6))) }
                7, 8 ->
                    anyLine()?.let { (item, date) ->
                        planning.days.setStatus(item, date, if (random.nextBoolean()) OccurrenceStatus.DONE else OccurrenceStatus.OPEN)
                    }
                9 -> anyLine()?.let { (item, date) -> planning.days.setStatus(item, date, OccurrenceStatus.SKIPPED) }
                10 ->
                    anyLine()?.let { (item, date) ->
                        planning.days.moveToDate(item, date, date.plus(random.nextInt(1, 4), DateTimeUnit.DAY))
                    }
                11 ->
                    liveItems().pick()?.let {
                        if (random.nextInt(3) == 0) {
                            planner.schedules.create(
                                Schedule(
                                    "ws${++counter}",
                                    it["id"]!!,
                                    Recurrence.Daily,
                                    day(-6),
                                    endDate = if (random.nextBoolean()) day(-1) else null,
                                ),
                            )
                        }
                    }
                12, 13 ->
                    liveItems().pick()?.let {
                        planning.timeLog.logTime(
                            it["id"]!!,
                            day(random.nextInt(-6, 1)),
                            random.nextInt(1, 60),
                        )
                    }
                14 -> if (random.nextBoolean()) liveItems().pick()?.let { planner.items.delete(it["id"]!!) }
                15, 16 ->
                    liveProjects().pick()?.let {
                        val before = liveItems().map { row -> row["id"]!! }.toSet()
                        planner.projects.delete(it["id"]!!)
                        keptByProject += before - liveItems().map { row -> row["id"]!! }.toSet()
                    }
                // D49: notes written in the app (Edit project), sometimes cleared
                17 ->
                    liveProjects().pick()?.let {
                        planner.projects.update(it["id"]!!) { p -> p.copy(notes = listOf("", "app a", "app b").random(random)) }
                    }
                else -> importAndCheck(randomFile())
            }
        } catch (refused: IllegalStateException) {
            // a moved line refuses writes
        } catch (refused: IllegalArgumentException) {
            // e.g. the item is not placeable
        }
    }

    private fun anyLine(): Pair<String, LocalDate>? {
        val live = liveItems().map { it["id"] }.toSet()
        return t.driver
            .table("occurrence")
            .values
            .filter { it["deleted"] == "0" && it["item_id"] in live && it["status"] != "MOVED" }
            .pick()
            ?.let { it["item_id"]!! to LocalDate.parse(it["date"]!!) }
    }

    fun randomFile(): ImportFile {
        val tasks = (0 until 18).map { "T$it" }.shuffled(random).toMutableList()

        fun task(depth: Int): ImportTask {
            val id = tasks.removeAt(0)
            val subtasks =
                if (depth <
                    3
                ) {
                    List(random.nextInt(0, 3)) { it }.mapNotNull { if (tasks.isEmpty()) null else task(depth + 1) }
                } else {
                    emptyList()
                }
            return ImportTask(
                id,
                "Title " + random.nextInt(3),
                notes = listOf(null, null, "", "n1")[random.nextInt(4)],
                dueDate = listOf(null, null, Stated<LocalDate?>(null), Stated<LocalDate?>(day(3)))[random.nextInt(4)],
                priority = random.nextInt(4),
                done = random.nextBoolean(),
                subtasks = subtasks,
            )
        }
        return ImportFile(
            (0 until 6).map { "P$it" }.shuffled(random).take(random.nextInt(1, 4)).map { id ->
                ImportProject(
                    id,
                    "Name " + random.nextInt(3),
                    notes = listOf(null, null, "", "pn1", "pn2").random(random),
                    tasks =
                        List(random.nextInt(0, 4)) {
                            it
                        }.mapNotNull { if (tasks.isEmpty()) null else task(0) },
                )
            },
        )
    }

    suspend fun importAndCheck(file: ImportFile) {
        val before = t.driver.db()
        val countedBefore = counted(planner)
        val preview = planning.importer.preview(file)
        assertEquals(before, t.driver.db(), "the preview wrote something")
        val summary = planning.importer.apply(file)
        assertEquals(preview, summary, "what was written differs from the preview")
        val after = t.driver.db()
        check(file, summary, before, after)

        val again = planning.importer.apply(file)
        assertTrue(
            again.changesNothing && again.dayTicks + again.dayUnticks + again.markedDone + again.reopened == 0,
            "second import: $again",
        )
        val twice = t.driver.db()
        assertEquals(after.getValue("change_log"), twice.getValue("change_log"), "the second import wrote changes")
        for (table in DATA) assertEquals(after.getValue(table), twice.getValue(table), "second import changed $table")

        val restored =
            before
                .getValue("item")
                .keys
                .filter { before.getValue("item").getValue(it)["deleted"] == "1" && after.getValue("item").getValue(it)["deleted"] == "0" }
                .toSet()
        keptByProject -= restored
        val restoredEntries =
            after
                .getValue("time_entry")
                .values
                .filter { it["deleted"] == "0" && it["occurrence_id"]!!.substringBeforeLast(':') in restored }
                .map { it["id"]!! }
        assertEquals(countedBefore + restoredEntries, counted(planner), "Stats time changed by the import (restored=$restored)")
    }

    /** Stats counts exactly the time of live items and of items that left with their project. */
    fun checkKeptTime() {
        val db = t.driver.db(listOf("item", "time_entry"))
        val expected =
            db
                .getValue("time_entry")
                .values
                .filter { entry ->
                    val item = entry["occurrence_id"]!!.substringBeforeLast(':')
                    entry["deleted"] == "0" &&
                        (db.getValue("item")[item]?.get("deleted") != "1" || item in keptByProject && entry["ended_at"] != null)
                }.map { it["id"]!! }
                .toSet()
        assertEquals(expected, counted(planner), "kept=$keptByProject")
    }

    private fun check(
        file: ImportFile,
        s: ImportSummary,
        before: Db,
        after: Db,
    ) {
        for (table in listOf("schedule", "time_entry", "day_setting", "settings", "peer_cursor")) {
            assertEquals(before.getValue(table), after.getValue(table), "$table was touched")
        }
        val fileTasks = file.projects.flatMap { flatten(it.tasks) }.associateBy { it.externalId }
        val fileProjects = file.projects.associateBy { it.externalId }
        val oldItems = before.getValue("item")
        val newItems = after.getValue("item")
        val oldProjects = before.getValue("project")
        val newProjects = after.getValue("project")
        assertTrue(newItems.keys.containsAll(oldItems.keys), "an item row vanished")
        assertTrue(newProjects.keys.containsAll(oldProjects.keys), "a project row vanished")
        val doneBefore = effectivelyDone(before)
        val doneAfter = effectivelyDone(after)

        // occurrences: only completion, only of differing, non-repeating tasks of the file
        val oldLines = before.getValue("occurrence")
        val newLines = after.getValue("occurrence")
        assertEquals(oldLines.keys, newLines.keys, "a day line appeared or vanished")
        var ticks = 0
        var unticks = 0
        for ((id, old) in oldLines) {
            val now = newLines.getValue(id)
            val item = oldItems[old["item_id"]]
            val wanted = item?.get("external_id")?.let { fileTasks[it] }
            val differs =
                wanted != null && item["kind"] == "TASK" && wanted.done != (item["id"] in doneBefore) && !repeats(before, item["id"]!!)
            val from = if (wanted?.done == true) "OPEN" else "DONE"
            if (differs && old["deleted"] == "0" && old["status"] == from) {
                assertEquals(if (from == "OPEN") "DONE" else "OPEN", now["status"], "line $id not flipped")
                assertEquals(from == "OPEN", now["completed_at"] != null, "completed_at of $id")
                assertEquals(old - "status" - "completed_at", now - "status" - "completed_at", "line $id changed beyond completion")
                if (from == "OPEN") ticks++ else unticks++
            } else {
                assertEquals(old, now, "line $id must be left alone")
            }
        }
        assertEquals(ticks to unticks, s.dayTicks to s.dayUnticks, "tick counts")

        // the file rows are there, once, live, with the file's values
        for ((ext, project) in fileProjects) {
            val row = newProjects.values.single { it["external_id"] == ext }
            assertEquals("0", row["deleted"], "project $ext")
            assertEquals(project.name, row["name"])
            // D49 / D50: absent keeps; "" clears what is there but writes nothing where there were none
            val old = oldProjects[row["id"]]?.get("notes")
            val notes =
                when {
                    project.notes == null -> old
                    project.notes.isEmpty() && old == null -> null
                    else -> project.notes
                }
            assertEquals(notes, row["notes"], "notes of project $ext (file ${project.notes}, before $old)")
        }
        for ((ext, task) in fileTasks) {
            val row = newItems.values.single { it["external_id"] == ext }
            val id = row["id"]!!
            val old = oldItems[id]
            assertEquals("0", row["deleted"], "task $ext")
            assertEquals(task.title, row["title"])
            assertEquals(task.notes ?: old?.get("notes") ?: "", row["notes"], "notes of $ext")
            val due = if (task.dueDate != null) task.dueDate.value?.toString() else old?.get("due_date")
            assertEquals(due, row["due_date"], "due date of $ext")
            if (row["kind"] == "TASK") assertEquals(task.done, id in doneAfter, "done state of $ext: $row")
        }

        // everything else about an old row stays; rows outside the file only ever come out of the trash
        val needed = HashSet<String>()
        val neededProjects = HashSet<String>()
        newItems.values.filter { it["external_id"] in fileTasks }.forEach { start ->
            var cursor: Row? = start
            var project: String? = null
            while (cursor != null) {
                needed += cursor["id"]!!
                if (project == null) project = cursor["project_id"]
                cursor = cursor["parent_id"]?.let { newItems[it] }
            }
            project?.let { neededProjects += it }
        }
        var updated = 0
        var unchanged = 0
        var marked = 0
        var reopened = 0
        for ((id, old) in oldItems) {
            val now = newItems.getValue(id)
            val task = old["external_id"]?.let { fileTasks[it] }
            val allowed = if (task == null) setOf("deleted") else setOf("deleted", "title", "notes", "due_date", "done_override")
            assertEquals(old - allowed, now - allowed, "item $id: a column the import must not touch changed")
            if (now["deleted"] != old["deleted"]) {
                assertEquals("1" to "0", old["deleted"] to now["deleted"], "import deleted $id")
                assertTrue(id in needed, "restored $id which the file does not need")
            }
            if (task != null) {
                val differs = old["kind"] == "TASK" && task.done != (id in doneBefore)
                if (differs && task.done) marked++
                if (differs && !task.done) reopened++
                if (old["deleted"] == "0") {
                    if (old != now || differs) updated++ else unchanged++
                }
            }
        }
        var projectsUpdated = 0
        for ((id, old) in oldProjects) {
            val now = newProjects.getValue(id)
            val row = old["external_id"]?.let { fileProjects[it] }
            val allowed = if (row == null) setOf("deleted") else setOf("deleted", "name", "notes")
            assertEquals(old - allowed, now - allowed, "project $id: a column the import must not touch changed")
            if (now["deleted"] != old["deleted"]) {
                assertEquals("1" to "0", old["deleted"] to now["deleted"], "import deleted project $id")
                assertTrue(row != null || id in neededProjects, "restored project $id which the file does not need")
            }
            if (row != null && old["deleted"] == "0") {
                if (old["name"] != now["name"] || old["notes"] != now["notes"]) projectsUpdated++ else unchanged++
            }
        }
        val restoredItems = oldItems.keys.count { oldItems.getValue(it)["deleted"] != newItems.getValue(it)["deleted"] }
        val restoredProjects = oldProjects.keys.count { oldProjects.getValue(it)["deleted"] != newProjects.getValue(it)["deleted"] }
        assertEquals(newItems.size - oldItems.size, s.tasksAdded, "tasks added")
        assertEquals(newProjects.size - oldProjects.size, s.projectsAdded, "projects added")
        assertEquals(restoredItems, s.tasksRestored, "tasks restored")
        assertEquals(restoredProjects, s.projectsRestored, "projects restored")
        assertEquals(updated, s.tasksUpdated, "tasks updated")
        assertEquals(projectsUpdated, s.projectsUpdated, "projects updated")
        assertEquals(unchanged, s.unchanged, "unchanged")
        assertEquals(marked to reopened, s.markedDone to s.reopened, "marked done / reopened")
    }
}

/** A driver that throws at the [failAt]th write statement once armed. */
private class FailingDriver(
    private val real: SqlDriver,
) : SqlDriver by real {
    var failAt = 0
    var seen = 0

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        if (failAt > 0 && ++seen == failAt) error("injected at statement $failAt")
        return real.execute(identifier, sql, parameters, binders)
    }
}

/** Tester (T-017): the import attacked with random histories and files, replicas, failures, hostile and huge input. */
class TesterImportTest {
    @Test
    fun randomHistoriesAndFilesKeepEveryImportRuleAndTheKeptTime() =
        runBlocking<Unit> {
            val totals = IntArray(5)
            for (seed in 1L..40L) {
                val world = World(seed)
                try {
                    repeat(120) {
                        world.step()
                        world.checkKeptTime()
                    }
                    repeat(3) {
                        val file = world.randomFile()
                        val s = world.planning.importer.preview(file)
                        totals[0] += s.tasksRestored
                        totals[1] += s.projectsRestored
                        totals[2] += s.dayTicks
                        totals[3] += s.dayUnticks
                        totals[4] += s.tasksUpdated
                        world.importAndCheck(file)
                        world.checkKeptTime()
                        repeat(10) { world.step() }
                    }
                } catch (failure: Throwable) {
                    throw AssertionError("seed $seed: ${failure.message}", failure)
                }
            }
            println("fuzz coverage restoredTasks/restoredProjects/ticks/unticks/updated = ${totals.toList()}")
            assertTrue(totals.all { it > 20 }, "the fuzz did not reach every path: ${totals.toList()}")
        }

    // ------------------------------------------------ replicas ------------------------------------------------------

    private suspend fun converge(seed: Long) {
        val a = World(seed, TestPlanner("a"))
        val b = World(seed + 1_000_003, TestPlanner("b"))
        repeat(60) { a.step() }
        val shared = a.planner.changes.all()
        b.planner.writer.applyRemote(shared.shuffled(b.random))
        for (table in DATA - "settings") {
            assertEquals(
                a.t.driver.table(table),
                b.t.driver.table(table),
                "replica differs before the import: $table",
            )
        }

        // the two work apart: A imports, B edits (and imports another file)
        b.t.clock.nowMs += 1
        val file = a.randomFile()
        a.planning.importer.apply(file)
        repeat(8) { a.step() }
        repeat(12) { b.step() }

        repeat(2) {
            val fromA = a.planner.changes.all()
            val fromB = b.planner.changes.all()
            a.planner.writer.applyRemote(fromB.shuffled(a.random))
            b.planner.writer.applyRemote(fromA.shuffled(b.random) + fromA.take(20))
        }
        for (table in DATA + "field_clock") {
            val left =
                a.t.driver
                    .table(table)
                    .values
                    .map { it.toString() }
                    .sorted()
            val right =
                b.t.driver
                    .table(table)
                    .values
                    .map { it.toString() }
                    .sorted()
            assertEquals(left, right, "$table did not converge")
        }
        assertEquals(counted(a.planner), counted(b.planner), "replicas disagree about the time that counts")
    }

    @Test
    fun replicasConvergeAfterImportsAndConcurrentEdits() =
        runBlocking<Unit> {
            checkAll(PropTestConfig(seed = 17_017L, iterations = 30), Arb.long(1L..1_000_000L)) { seed -> converge(seed) }
        }

    @Test
    fun theChangeLogOfTheReleasedV2DatabaseStillRebuildsItsRows() =
        runBlocking<Unit> {
            val bytes = assertNotNull(javaClass.classLoader.getResource("golden/v2/planner.db")).readBytes()
            val file = Files.createTempDirectory("tester-log").resolve("planner.db").also { Files.write(it, bytes) }
            val driver = JvmDriverFactory(file).create()
            val old = Planner(driver, TestClock(TestPlanner.START_MS), { TimeZone.UTC }, context = EmptyCoroutineContext)
            val fresh = TestPlanner("fresh")
            val log = old.changes.all()
            assertTrue(log.size > 100)
            fresh.planner.writer.applyRemote(log.shuffled(Random(3)))
            for (table in DATA) assertEquals(driver.table(table).toSortedMap(), fresh.driver.table(table).toSortedMap(), table)
            driver.close()
        }

    // ------------------------------------------------ atomicity -----------------------------------------------------

    private fun tree(
        projectName: String,
        done: Boolean,
        extra: Boolean,
    ) = ImportFile(
        listOfNotNull(
            ImportProject(
                "P",
                projectName,
                notes = "notes $projectName",
                tasks =
                    listOfNotNull(
                        ImportTask("A", "A $projectName", done = done, subtasks = listOf(ImportTask("A1", "A1", done = done))),
                        ImportTask("B", "B", done = done),
                        if (extra) ImportTask("N", "new", done = true) else null,
                    ),
            ),
            if (extra) ImportProject("Q", "new project", notes = "Q notes", tasks = listOf(ImportTask("N2", "new too"))) else null,
        ),
    )

    @Test
    fun aFailureAtAnyWriteStatementLeavesTheDatabaseUntouched() =
        runBlocking<Unit> {
            var n = 1
            while (true) {
                val real = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) }
                val failing = FailingDriver(real)
                var ids = 0
                val planner =
                    Planner(failing, TestClock(TestPlanner.START_MS), {
                        TimeZone.UTC
                    }, ids = { "f-${++ids}" }, deviceIds = { "a" }, context = EmptyCoroutineContext)
                val planning = Planning(planner)
                // an import, then days on the tasks, then the project goes to the trash: the next import does everything
                planning.importer.apply(tree("old", done = false, extra = false))
                val items =
                    planner.items
                        .observeAll()
                        .first()
                        .associate { it.externalId to it.id }
                for (key in listOf("A", "A1", "B")) {
                    planning.backlog.addToDay(items.getValue(key), day(-1))
                    planning.backlog.addToDay(items.getValue(key), day(1))
                }
                planner.projects.delete(
                    planner.projects
                        .observeAll()
                        .first()
                        .single()
                        .id,
                )
                val file = tree("renamed", done = true, extra = true)
                val expected = planning.importer.preview(file)
                assertEquals(
                    listOf(1, 3, 6, 1, 2),
                    listOf(
                        expected.projectsRestored,
                        expected.tasksRestored,
                        expected.dayTicks,
                        expected.projectsAdded,
                        expected.tasksAdded,
                    ),
                    "$expected",
                )
                val before = real.db()
                failing.failAt = n
                val result = runCatching { planning.importer.apply(file) }
                if (result.isSuccess) break
                assertTrue("injected" in result.exceptionOrNull()!!.message.orEmpty(), "other failure: ${result.exceptionOrNull()}")
                assertEquals(before, real.db(), "statement $n left something behind")
                // and the same planner can still import afterwards
                if (n % 25 == 0) {
                    failing.failAt = 0
                    assertEquals(expected, planning.importer.apply(file))
                }
                n++
            }
            println("atomicity: every one of ${n - 1} write statements failed in turn")
            assertTrue(n > 100)
        }

    // ------------------------------------------------ project notes (D49, D50) ---------------------------------------

    @Test
    fun projectNotesFollowTheFileForEveryCombination() =
        runBlocking<Unit> {
            val odd = "  Ä 漢字 \uD83C\uDFAF\n\n\"q\" \\ ' ; -- "
            // null = the key is absent from the file
            val stated = listOf(null, "null", "\"\"", JsonPrimitive("new").toString(), JsonPrimitive(odd).toString(), "\"   \"")
            for (before in listOf(null, "", "old", odd)) {
                for (value in stated) {
                    val t = TestPlanner("a")
                    val importer = Planning(t.planner).importer
                    t.planner.projects.create(Project("p", "N", externalId = "x", notes = before))
                    val field = if (value == null) "" else ""","notes":$value"""
                    val parsed =
                        ImportParser.parse(
                            doc("""[{"externalId":"x","name":"N"$field},{"externalId":"y","name":"M"$field}]""").encodeToByteArray(),
                        )
                    assertTrue(parsed is ImportParseResult.Valid, "$parsed")
                    val text = value?.let { (Json.parseToJsonElement(it) as? JsonPrimitive)?.contentOrNull ?: "" }
                    val expected = if (text == null || (text == "" && before == null)) before else text
                    val logged =
                        t.planner.changes
                            .all()
                            .size
                    val summary = importer.apply(parsed.file)
                    val rows =
                        t.driver
                            .table("project")
                            .values
                            .associateBy { it["external_id"] }
                    val case = "before=$before file=$value"
                    assertEquals(expected, rows.getValue("x")["notes"], case)
                    assertEquals(text?.ifEmpty { null }, rows.getValue("y")["notes"], "new project, $case")
                    val changed = expected != before
                    assertEquals(if (changed) 1 to 0 else 0 to 1, summary.projectsUpdated to summary.unchanged, case)
                    val notesWrites =
                        t.planner.changes
                            .all()
                            .drop(logged)
                            .count { it.key.field == "notes" }
                    assertEquals((if (changed) 1 else 0) + (if (text.isNullOrEmpty()) 0 else 1), notesWrites, case)
                    assertTrue(importer.apply(parsed.file).changesNothing, case)
                }
            }
            for (wrong in listOf("1", "true", "[]", "{}")) {
                assertEquals(listOf("\$.projects[0].notes"), invalidPaths(doc("""[{"externalId":"x","name":"N","notes":$wrong}]""")))
            }
        }

    // ------------------------------------------------ skip and unskip (N1) -------------------------------------------

    @Test
    fun skipAndUnskipLeaveAnImportedStateWhileTickAndUntickReplaceIt() =
        runBlocking<Unit> {
            for (done in listOf(true, false)) {
                val t = TestPlanner("a")
                val p = Planning(t.planner)

                fun file(state: Boolean) = ImportFile(listOf(ImportProject("P", "P", tasks = listOf(ImportTask("A", "A", done = state)))))
                p.importer.apply(file(done))
                val id =
                    t.planner.items
                        .observeAll()
                        .first()
                        .single()
                        .id

                fun isDone() = id in PlanningStore(t.planner).loadAll().doneItemIds
                if (!done) {
                    // a repeating task with a ticked day that a file then reopens: the override says "not done"
                    t.planner.schedules.create(Schedule("s", id, Recurrence.Daily, day(-3)))
                    p.days.setStatus(id, day(-1), OccurrenceStatus.DONE)
                    p.importer.apply(file(false))
                } else {
                    p.backlog.addToDay(id, day(0))
                }
                assertEquals(done, isDone())
                repeat(3) {
                    p.days.setStatus(id, day(0), OccurrenceStatus.SKIPPED)
                    assertEquals(done, isDone(), "skip of an open day")
                    p.days.setStatus(id, day(0), OccurrenceStatus.OPEN)
                    assertEquals(done, isDone(), "unskip")
                }
                // the user's own tick and untick still replace what the file said
                p.days.setStatus(id, day(0), OccurrenceStatus.SKIPPED)
                p.days.setStatus(id, day(0), OccurrenceStatus.DONE)
                assertTrue(isDone(), "tick of a skipped day")
                p.days.setStatus(id, day(0), OccurrenceStatus.OPEN)
                assertEquals(false, isDone(), "untick")
            }
        }

    // ------------------------------------------------ repeated keys ---------------------------------------------------

    /** Random JSON with keys and strings made of the scanner's special characters; [first] is the first repeated key. */
    private class RandomJson(
        private val random: Random,
    ) {
        var first: String? = null
        private val words = listOf("a", "b", "notes", "", "{", "}", "[", ",", ":", "\"", "\\", "\":", "é", "\n", "x y", "\uD83C\uDFAF")

        private fun space() = listOf("", "", " ", "\n", "\t", "\r\n  ").random(random)

        /** The word as a JSON string, sometimes with every character escaped (the same key, another spelling). */
        private fun quoted(word: String) =
            if (random.nextInt(4) == 0) {
                word.map { "\\u" + it.code.toString(16).padStart(4, '0') }.joinToString("", "\"", "\"")
            } else {
                JsonPrimitive(word).toString()
            }

        fun value(
            path: String,
            depth: Int,
        ): String =
            space() +
                when (if (depth > 3) random.nextInt(2) else random.nextInt(4)) {
                    0 -> listOf("1", "true", "null", "-2.5e3").random(random)
                    1 -> quoted(words.random(random))
                    2 -> (0 until random.nextInt(4)).joinToString(",", "[", space() + "]") { value("$path[$it]", depth + 1) }
                    else -> obj(path, depth)
                } + space()

        private fun obj(
            path: String,
            depth: Int,
        ): String {
            val used = mutableSetOf<String>()
            return (0 until random.nextInt(6)).joinToString(",", "{", space() + "}") {
                val key = words.random(random)
                if (!used.add(key) && first == null) first = "$path.$key"
                space() + quoted(key) + space() + ":" + value("$path.$key", depth + 1)
            }
        }
    }

    @Test
    fun aRepeatedKeyIsFoundExactlyWhenOneObjectHasIt() {
        var with = 0
        var without = 0
        for (seed in 0 until 6000) {
            val json = RandomJson(Random(seed))
            val text = json.value("$", 0)
            val result = ImportParser.parse(text.encodeToByteArray())
            assertTrue(result is ImportParseResult.Invalid)
            val repeated = result.errors.singleOrNull()?.takeIf { it.message == "appears twice in the same object" }
            assertEquals(json.first, repeated?.path, "seed $seed: $text")
            if (json.first == null) without++ else with++
        }
        assertTrue(with > 500 && without > 500, "$with / $without")
    }

    @Test
    fun mangledFilesNeverThrow() {
        val good = File("../docs/import/asana-open-tasks.json").readText().take(1500) + "]}]}"
        val small = """{"format":"planner-import","version":1,"projects":[{"externalId":"p\\\"","name":"n","notes":"{[,:","tasks":[]}]}"""
        val alphabet = "{}[]\",:\\ a1\n\u0001"
        val random = Random(20261223)
        repeat(30_000) {
            val text = StringBuilder(if (random.nextBoolean()) small else good)
            repeat(random.nextInt(1, 5)) {
                val at = random.nextInt(maxOf(1, text.length))
                if (text.isEmpty()) text.append("{")
                when (random.nextInt(4)) {
                    0 -> text.deleteAt(at)
                    1 -> text.insert(at, alphabet.random(random))
                    2 -> text.setCharAt(at, alphabet.random(random))
                    else -> text.setLength(at + 1)
                }
            }
            val outcome = runCatching { ImportParser.parse(text.toString().encodeToByteArray()) }
            assertTrue(outcome.isSuccess, "threw ${outcome.exceptionOrNull()} for $text")
        }
    }

    // ------------------------------------------------ the real file -------------------------------------------------

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.list(name: String): List<JsonObject> = (this[name] as? JsonArray).orEmpty().map { it.jsonObject }

    @Test
    fun theAsanaExportArrivesExactlyAsTheFileSaysRowForRow() =
        runBlocking<Unit> {
            val bytes = File("../docs/import/asana-open-tasks.json").readBytes()
            val json = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            val t = TestPlanner("a")
            val parsed = ImportParser.parse(bytes)
            assertTrue(parsed is ImportParseResult.Valid, "$parsed")
            val importer = Planning(t.planner).importer
            val preview = importer.preview(parsed.file)
            val summary = importer.apply(parsed.file)
            assertEquals(preview, summary)

            val projects =
                t.driver
                    .table("project")
                    .values
                    .sortedBy { it["sort_key"] }
            val items =
                t.driver
                    .table("item")
                    .values
                    .sortedBy { it["sort_key"] }
            val expected = json.getValue("projects").jsonArray.map { it.jsonObject }
            assertEquals(
                expected.map { it.text("externalId") to it.text("name")!!.trim() },
                projects.map { it["external_id"] to it["name"] },
            )

            var tasks = 0
            var done = 0
            var subtasks = 0
            var deepest = 0

            fun compare(
                file: List<JsonObject>,
                rows: List<Row>,
                depth: Int,
                projectId: String?,
                parentId: String?,
            ) {
                assertEquals(
                    file.map { it.text("externalId") },
                    rows.map { it["external_id"] },
                    "children of $parentId / $projectId, in order",
                )
                for ((task, row) in file.zip(rows)) {
                    tasks++
                    if (depth > 0) subtasks++
                    deepest = maxOf(deepest, depth)
                    val isDone = (task["done"] as? JsonPrimitive)?.booleanOrNull == true
                    if (isDone) done++
                    assertEquals(task.text("title")!!.trim(), row["title"])
                    assertEquals(task.text("notes").orEmpty(), row["notes"])
                    assertEquals(task.text("dueDate"), row["due_date"])
                    assertEquals(
                        mapOf(null to "0", "low" to "1", "medium" to "2", "high" to "3").getValue(task.text("priority")),
                        row["priority"],
                    )
                    assertEquals(if (isDone) "1" else null, row["done_override"])
                    assertEquals("TASK", row["kind"])
                    assertEquals(projectId to parentId, row["project_id"] to row["parent_id"])
                    compare(task.list("subtasks"), items.filter { it["parent_id"] == row["id"] }, depth + 1, null, row["id"])
                }
            }
            for ((file, row) in expected.zip(projects)) {
                compare(file.list("tasks"), items.filter { it["project_id"] == row["id"] }, 0, row["id"], null)
            }
            assertEquals(items.size, tasks, "a row not reached from any project")
            println("asana: ${projects.size} projects, $tasks tasks, $done done, $subtasks subtasks, depth $deepest")
            assertEquals(ImportSummary(projectsAdded = expected.size, tasksAdded = tasks), summary)
            val raw = bytes.decodeToString()
            assertEquals(Regex("\"externalId\": \"asana:").findAll(raw).count(), tasks)
            assertEquals(Regex("\"externalId\": \"asana-section:").findAll(raw).count(), projects.size)
            assertEquals(Regex("\"done\": true").findAll(raw).count(), done)
        }

    // ------------------------------------------------ hostile files --------------------------------------------------

    private fun doc(projects: String) = """{"format":"planner-import","version":1,"projects":$projects}"""

    private fun invalidPaths(text: String): List<String> {
        val result = ImportParser.parse(text.encodeToByteArray())
        assertTrue(result is ImportParseResult.Invalid, "accepted: ${text.take(200)}")
        return result.errors.map { it.path }
    }

    @Test
    fun brokenFilesAreRefusedWithAPath() {
        val task = """{"externalId":"t","title":"x"}"""
        val good = doc("""[{"externalId":"p","name":"P","tasks":[$task]}]""")
        assertTrue(ImportParser.parse(good.encodeToByteArray()) is ImportParseResult.Valid)
        // every truncation of a good file is refused, never half read and never a crash
        for (length in 0 until good.length) invalidPaths(good.take(length))
        for (tail in listOf("x", "{}", "]", ",", " 1", "//c")) invalidPaths(good + tail)
        for (text in listOf(
            "",
            "null",
            "[]",
            "5",
            "\"x\"",
            "{'format':1}",
            "{format:\"planner-import\"}",
            doc("[],"),
            doc("{}"),
            doc("null"),
        )) {
            invalidPaths(text)
        }
        assertEquals(listOf("\$.format"), invalidPaths("""{"format":"planner","version":1,"projects":[]}"""))
        for (version in listOf("2", "0", "\"1\"", "1.5", "true", "null", "[1]", "99999999999999999999")) {
            assertEquals(listOf("\$.version"), invalidPaths("""{"format":"planner-import","version":$version,"projects":[]}"""), version)
        }
        val fields =
            mapOf(
                "title" to listOf("1", "true", "null", "\"\"", "\"   \"", "[]", "{}", "abc"),
                "externalId" to listOf("1", "null", "\"\"", "abc"),
                "notes" to listOf("1", "true", "[]", "abc"),
                "dueDate" to
                    listOf(
                        "\"2027-02-29\"",
                        "\"2027-13-01\"",
                        "\"2027-1-5\"",
                        "\"05.01.2027\"",
                        "\"\"",
                        "20270105",
                        "\"2027-01-05T10:00\"",
                    ),
                "done" to listOf("\"true\"", "1", "0", "null", "yes", "[]"),
                "priority" to listOf("\"High\"", "\"urgent\"", "3", "\"\""),
                "subtasks" to listOf("null", "{}", "1", "[1]", "[null]"),
                "dueTime" to listOf("\"10:00\""),
            )
        for ((field, values) in fields) {
            for (value in values) {
                val row =
                    JsonObject(
                        mapOf<String, JsonElement>("externalId" to JsonPrimitive("t"), "title" to JsonPrimitive("x")) - field,
                    ).toString()
                val text =
                    doc(
                        """[{"externalId":"p","name":"P","tasks":[${row.dropLast(
                            1,
                        )}${if (row.length > 2) "," else ""}"$field":$value}]}]""",
                    )
                val paths = invalidPaths(text)
                assertTrue(paths.all { it.startsWith("\$.projects[0].tasks[0].$field") }, "$field=$value -> $paths")
            }
        }
        // duplicates, at any depth and across projects
        assertEquals(
            listOf("\$.projects[1].externalId"),
            invalidPaths(doc("""[{"externalId":"p","name":"a"},{"externalId":"p","name":"b"}]""")),
        )
        assertEquals(
            listOf("\$.projects[1].tasks[0].subtasks[0].externalId"),
            invalidPaths(
                doc(
                    """[{"externalId":"p","name":"a","tasks":[$task]},{"externalId":"q","name":"b","tasks":[{"externalId":"u","title":"y","subtasks":[$task]}]}]""",
                ),
            ),
        )
        val bad = listOf(0xC3.toByte(), 0x28.toByte())
        assertTrue(
            ImportParser.parse(
                (
                    good.substringBefore("x").encodeToByteArray().toList() + bad +
                        good.substringAfter("x").encodeToByteArray().toList()
                ).toByteArray(),
            ) is ImportParseResult.Invalid,
        )
        assertTrue(ImportParser.parse(good.toByteArray(Charsets.UTF_16)) is ImportParseResult.Invalid)
    }

    @Test
    fun deepAndHugeFilesAreRefusedWithoutACrashAndUnicodeSurvives() =
        runBlocking<Unit> {
            for (text in listOf(
                "[".repeat(1_000_000),
                "{\"a\":".repeat(500_000),
                "}".repeat(100_000) + "[".repeat(100_000),
                "\"" + "[".repeat(100_000),
                "[]" + "[".repeat(100_000),
            )) {
                invalidPaths(text)
            }

            fun nested(levels: Int): String {
                var inner = ""
                for (i in levels downTo 1) inner = """{"externalId":"n$i","title":"L$i","subtasks":[$inner]}"""
                return doc("""[{"externalId":"p","name":"P","tasks":[$inner]}]""")
            }
            var deepest = 0
            for (levels in 1..150) {
                if (ImportParser.parse(nested(levels).encodeToByteArray()) is ImportParseResult.Valid) deepest = levels
            }
            println("deepest accepted subtask nesting: $deepest")
            assertTrue(deepest >= 50)
            val t = TestPlanner("a")
            val planning = Planning(t.planner)
            val file = (ImportParser.parse(nested(deepest).encodeToByteArray()) as ImportParseResult.Valid).file
            assertEquals(deepest, planning.importer.apply(file).tasksAdded)
            assertTrue(planning.importer.apply(file).changesNothing)
            assertEquals(
                1,
                planning.backlog
                    .observeTree()
                    .first()
                    .size
                    .coerceAtMost(1),
            )

            val odd = "Ä ü 漢字 \uD83C\uDFAF \u202E rtl \" \\ \n tab\t ' ; DROP TABLE item; --"
            val encoded = JsonPrimitive(odd).toString()
            val text =
                "\uFEFF" +
                    doc("""[{"externalId":$encoded,"name":$encoded,"tasks":[{"externalId":$encoded,"title":$encoded,"notes":$encoded}]}]""")
            val parsed = ImportParser.parse(text.encodeToByteArray()) as ImportParseResult.Valid
            val u = TestPlanner("u")
            val importer = Planning(u.planner).importer
            importer.apply(parsed.file)
            val row =
                u.driver
                    .table("item")
                    .values
                    .single()
            assertEquals(listOf(odd, odd, odd), listOf(row["external_id"], row["title"], row["notes"]))
            assertTrue(importer.apply(parsed.file).changesNothing)
        }

    @Test
    fun theLargestAllowedFileImportsAndReImports() =
        runBlocking<Unit> {
            val projects =
                (0 until 10).joinToString(",", "[", "]") { p ->
                    val count = 999
                    val tasks =
                        (0 until count).joinToString(",") {
                            """{"externalId":"asana:$p-$it","title":"Task $it of project $p","notes":"some notes","dueDate":"2027-01-15"}"""
                        }
                    """{"externalId":"asana-section:$p","name":"Project $p","tasks":[$tasks]}"""
                }
            val bytes = doc(projects).encodeToByteArray()
            assertTrue(bytes.size < ImportParser.MAX_BYTES)
            val parsed = ImportParser.parse(bytes)
            assertTrue(parsed is ImportParseResult.Valid, "$parsed".take(300))
            val rows = parsed.file.projects.sumOf { 1 + it.tasks.size }
            assertEquals(ImportParser.MAX_ROWS, rows, "exactly the limit")
            val file = Files.createTempDirectory("tester-max").resolve("planner.db")
            val driver = JvmDriverFactory(file).create()
            val planner = Planner(driver, TestClock(TestPlanner.START_MS), { TimeZone.UTC }, context = EmptyCoroutineContext)
            val importer = Planning(planner).importer
            var started = System.currentTimeMillis()

            fun lap(what: String) {
                println("largest file ($rows rows, ${bytes.size} bytes): $what ${System.currentTimeMillis() - started} ms")
                started = System.currentTimeMillis()
            }
            importer.preview(parsed.file)
            lap("preview")
            val s = importer.apply(parsed.file)
            lap("apply")
            assertEquals(rows, s.projectsAdded + s.tasksAdded)
            assertTrue(importer.apply(parsed.file).changesNothing)
            lap("re-import")
            PlanningStore(planner).loadAll()
            lap("one planning load afterwards")
            driver.close()

            val tooMany =
                doc(
                    """[{"externalId":"p","name":"P","tasks":[${(0 until ImportParser.MAX_ROWS).joinToString(
                        ",",
                    ) { """{"externalId":"$it","title":"t"}""" }}]}]""",
                )
            assertEquals(listOf("\$"), invalidPaths(tooMany))
            Unit
        }
}
