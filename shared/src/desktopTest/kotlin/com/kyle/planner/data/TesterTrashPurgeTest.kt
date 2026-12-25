// refused random operations are expected and dropped; one long `when` draws them
@file:Suppress(
    "TooManyFunctions",
    "LargeClass",
    "MagicNumber",
    "LongMethod",
    "CyclomaticComplexMethod",
    "SwallowedException",
    "TooGenericExceptionCaught",
)

package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.kyle.planner.data.repo.RestoreResult
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.PlanningStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

private const val DAY = 86_400_000L
private const val MONTH = 30 * DAY
private val THU = LocalDate(2026, 12, 24)

private fun day(offset: Int) = THU.plus(offset, DateTimeUnit.DAY)

private typealias RawRow = Map<String, String?>
private typealias Raw = Map<String, List<RawRow>>

private val ALL_TABLES =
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
        "peer_cursor",
    )

private fun SqlDriver.strings(sql: String): List<RawRow> =
    executeQuery(null, sql, { cursor ->
        val rows = mutableListOf<List<String?>>()
        var width = -1
        while (cursor.next().value) {
            if (width < 0) {
                width = 0
                while (runCatching { cursor.getString(width) }.isSuccess) width++
            }
            rows += (0 until width).map { cursor.getString(it) }
        }
        QueryResult.Value(rows)
    }, 0).value.map { row -> row.indices.associate { "$it" to row[it] } }

private fun SqlDriver.table(name: String): List<RawRow> {
    val columns = strings("SELECT name FROM pragma_table_info('$name') ORDER BY cid").map { it.getValue("0")!! }
    return strings("SELECT ${columns.joinToString()} FROM $name ORDER BY ${columns.joinToString()}").map { row ->
        columns.indices.associate { columns[it] to row["$it"] }
    }
}

private fun SqlDriver.raw(): Raw = ALL_TABLES.associateWith { table(it) }

private fun SqlDriver.exec(sql: String) {
    execute(null, sql, 0)
}

/** A row of the trash: an item, or a project (`project = true`). */
private data class Key(
    val id: String,
    val project: Boolean = false,
)

/**
 * What one purge should do, worked out from raw rows and the delete times the test itself noted: rows erased, and rows
 * cut down to a stub (D57: an erased item with logged time keeps name, project and type).
 */
private data class Expected(
    val items: Set<String>,
    val projects: Set<String>,
    val schedules: Set<String>,
    val occurrences: Set<String>,
    val stubbedItems: Set<String>,
    val stubbedProjects: Set<String>,
)

/** What a stub may still say about an item or a project. */
private val KEPT_OF_ITEM = setOf("id", "kind", "title", "project_id", "parent_id", "deleted")
private val KEPT_OF_PROJECT = setOf("id", "name", "deleted")

/** Every other column, and the value it must have in a stub. */
private val SCRUBBED_ITEM: RawRow =
    mapOf(
        "notes" to "",
        "priority" to "0",
        "due_date" to null,
        "default_start_time" to null,
        "default_minutes" to null,
        "target_minutes" to null,
        "sort_key" to "",
        "archived" to "0",
        "external_id" to null,
        "done_override" to null,
        "reminder_minutes_before" to null,
    )
private val SCRUBBED_PROJECT: RawRow =
    mapOf("color" to "0", "archived" to "0", "sort_key" to "", "external_id" to null, "notes" to null)

private fun RawRow.scrubbed(
    kept: Set<String>,
    rest: RawRow,
): RawRow {
    assertEquals(kept + rest.keys, keys, "a column the stub rules do not know about")
    return this + rest
}

private fun Raw.sorted(): Raw = mapValues { (_, rows) -> rows.sortedBy { it.toString() } }

/**
 * The database a purge of [e] must leave: the erased rows gone, the stubs scrubbed to name, kind, project and parent
 * with no history but the delete and the stub mark, and everything else byte for byte what was there.
 */
private fun Raw.after(e: Expected): Raw {
    val goneItems = e.items + e.stubbedItems
    val goneProjects = e.projects + e.stubbedProjects

    fun historyOfGone(row: RawRow): Boolean {
        val id = row.getValue("entity_id")!!
        return when (row["entity"]) {
            "item" -> id in goneItems
            "project" -> id in goneProjects
            "occurrence" -> id.substringBeforeLast(':') in goneItems
            "schedule" -> id in e.schedules
            else -> false
        }
    }
    return mapValues { (table, rows) ->
        when (table) {
            "item" ->
                rows
                    .filterNot { it["id"] in e.items }
                    .map { if (it["id"] in e.stubbedItems) it.scrubbed(KEPT_OF_ITEM, SCRUBBED_ITEM) else it }
            "project" ->
                rows
                    .filterNot { it["id"] in e.projects }
                    .map { if (it["id"] in e.stubbedProjects) it.scrubbed(KEPT_OF_PROJECT, SCRUBBED_PROJECT) else it }
            "occurrence", "schedule" -> rows.filterNot { it["item_id"] in goneItems }
            "change_log" -> rows.filterNot { historyOfGone(it) }
            "field_clock" -> {
                val marks =
                    rows
                        .filter { it["field"] == "deleted" }
                        .filter {
                            (it["entity"] == "item" && it["entity_id"] in e.stubbedItems) ||
                                (it["entity"] == "project" && it["entity_id"] in e.stubbedProjects)
                        }
                assertEquals(e.stubbedItems.size + e.stubbedProjects.size, marks.size, "a stub without a delete clock")
                rows.filterNot { historyOfGone(it) } + marks + marks.map { it + ("field" to "erased") + ("value_json" to "true") }
            }
            else -> rows
        }
    }.sorted()
}

/** A random app history, with the oracle's own note of when each row was deleted and with what. */
private class History(
    seed: Long,
    val imports: Boolean,
) {
    val random = Random(seed)
    val t = TestPlanner("a")
    val planner = t.planner
    val planning = Planning(planner)
    private var counter = 0

    /** When each row that is in the trash now was deleted (the test clock at that moment). */
    val deletedAt = HashMap<Key, Long>()

    /** Which delete operation put it there. */
    private val batch = HashMap<Key, Int>()
    private var batches = 0

    var purged = 0
    var stubbed = 0
    var restores = 0
    var blocked = 0

    /** Every row the oracle has seen cut down to a stub. */
    private val stubs = HashSet<Key>()

    /** Those rows and their clocks as the purge left them: nothing the app does later may change them. */
    private var frozen: Raw = emptyMap()

    fun items() = t.driver.table("item")

    fun projects() = t.driver.table("project")

    private fun flags(): Map<Key, Boolean> =
        items().associate { Key(it.getValue("id")!!) to (it["deleted"] == "1") } +
            projects().associate { Key(it.getValue("id")!!, true) to (it["deleted"] == "1") }

    private fun live() = items().filter { it["deleted"] == "0" }

    private fun liveProjects() = projects().filter { it["deleted"] == "0" }

    private fun <T> Collection<T>.pick(): T? = if (isEmpty()) null else elementAt(random.nextInt(size))

    private fun anyLine(status: (String) -> Boolean = { it != "MOVED" }): Pair<String, LocalDate>? {
        val ids = live().mapTo(HashSet()) { it["id"] }
        return t.driver
            .table("occurrence")
            .filter { it["deleted"] == "0" && it["item_id"] in ids && status(it.getValue("status")!!) }
            .pick()
            ?.let { it.getValue("item_id")!! to LocalDate.parse(it.getValue("date")!!) }
    }

    /** Runs one operation and notes what it put in the trash or took out. */
    private suspend fun noting(op: suspend () -> Unit) {
        val before = flags()
        try {
            op()
        } catch (refused: IllegalStateException) {
            // a moved line refuses writes
        } catch (refused: IllegalArgumentException) {
            // e.g. not placeable on that day
        }
        val after = flags()
        val gone = after.filter { (key, deleted) -> deleted && before[key] != true }.keys
        if (gone.isNotEmpty()) batches++
        gone.forEach {
            deletedAt[it] = t.clock.nowMs
            batch[it] = batches
        }
        after.filterValues { !it }.keys.forEach {
            deletedAt.remove(it)
            batch.remove(it)
        }
    }

    suspend fun step() {
        t.clock.nowMs += listOf(1L, 60_000L, 3_600_000L, DAY, 3 * DAY, 9 * DAY).random(random)
        val choice = random.nextInt(if (imports) 23 else 22)
        if (choice == 20 || choice == 21) {
            restore()
            return
        }
        noting {
            when (choice) {
                0 -> planner.projects.create(Project("p${++counter}", "Project $counter", sortKey = "V$counter"))
                1, 2 ->
                    planner.items.create(
                        Item(
                            "i${++counter}",
                            ItemKind.TASK,
                            "Item $counter",
                            projectId = liveProjects().pick()?.get("id"),
                            sortKey = "V$counter",
                            externalId = if (random.nextInt(3) == 0) free() else null,
                        ),
                    )
                3, 4 ->
                    live().pick()?.let {
                        planner.items.create(
                            Item("i${++counter}", ItemKind.TASK, "Sub $counter", parentId = it["id"], sortKey = "V$counter"),
                        )
                    }
                5 -> {
                    val id = "i${++counter}"
                    planner.items.create(
                        Item(id, ItemKind.HABIT, "Habit $counter", projectId = liveProjects().pick()?.get("id"), sortKey = "V$counter"),
                    )
                    planner.schedules.create(Schedule("s$counter", id, Recurrence.Daily, day(random.nextInt(-8, 3))))
                }
                6, 7 -> live().pick()?.let { planning.backlog.addToDay(it.getValue("id")!!, day(random.nextInt(-8, 8))) }
                8 ->
                    anyLine()?.let { (item, date) ->
                        planning.timeline.setTimeFrame(item, date, LocalTime(random.nextInt(8, 12), 0), random.nextInt(15, 90))
                    }
                9 -> anyLine()?.let { (item, date) -> planning.days.setStatus(item, date, OccurrenceStatus.entries[random.nextInt(3)]) }
                10, 11 ->
                    anyLine()?.let { (item, date) ->
                        planning.days.moveToDate(item, date, date.plus(random.nextInt(1, 4), DateTimeUnit.DAY))
                    }
                12 -> anyLine { it == "MOVED" }?.let { (item, date) -> planning.days.undoMove(item, date) }
                13, 14 ->
                    live().pick()?.let { planning.timeLog.logTime(it.getValue("id")!!, day(random.nextInt(-8, 1)), random.nextInt(1, 90)) }
                15 ->
                    anyLine()?.let { (item, date) ->
                        planning.days.startTimer(item, date)
                        t.clock.nowMs += random.nextInt(30, 3_000) * 1_000L
                        if (random.nextBoolean()) {
                            planner.timeEntries
                                .observeRunning()
                                .first()
                                .forEach { planning.days.stopTimer(it.id) }
                        }
                    }
                16, 17 -> live().pick()?.let { planner.items.delete(it.getValue("id")!!) }
                18 -> liveProjects().pick()?.let { planner.projects.delete(it.getValue("id")!!) }
                19 -> anyLine()?.let { (_, date) -> planning.copy.copyDay(date, date.plus(random.nextInt(1, 5), DateTimeUnit.DAY)) }
                else -> planning.importer.apply(randomFile())
            }
        }
    }

    private fun free(): String? {
        // twins must create the same rows: a purge frees ids, so there they are never reused
        if (!imports) return "T$counter"
        val used = items().mapNotNull { it["external_id"] }.toSet()
        return (0 until 14).map { "T$it" }.filterNot { it in used }.pick()
    }

    fun randomFile(): ImportFile {
        val tasks = (0 until 14).map { "T$it" }.shuffled(random).toMutableList()

        fun task(depth: Int): ImportTask {
            val id = tasks.removeAt(0)
            val subs = if (depth < 2) random.nextInt(0, 3) else 0
            return ImportTask(
                id,
                "Imported $id",
                done = random.nextBoolean(),
                subtasks = (0 until subs).mapNotNull { if (tasks.isEmpty()) null else task(depth + 1) },
            )
        }
        return ImportFile(
            (0 until 3).map { "P$it" }.shuffled(random).take(random.nextInt(1, 3)).map { id ->
                ImportProject(id, "File $id", tasks = (0 until random.nextInt(0, 3)).mapNotNull { if (tasks.isEmpty()) null else task(0) })
            },
        )
    }

    // ---------------- restore, against the oracle's own idea of "deleted together" ----------------

    private class Tree(
        items: List<RawRow>,
        projects: List<RawRow>,
    ) {
        val items = items.associateBy { it.getValue("id")!! }
        val deletedProjects = projects.filter { it["deleted"] == "1" }.mapTo(HashSet()) { it.getValue("id")!! }

        /** The row above: the parent item, or else the project. */
        fun up(key: Key): Key? {
            if (key.project) return null
            val row = items.getValue(key.id)
            return row["parent_id"]?.let { Key(it) } ?: row["project_id"]?.let { Key(it, true) }
        }

        fun deleted(key: Key) = if (key.project) key.id in deletedProjects else items.getValue(key.id)["deleted"] == "1"
    }

    suspend fun restore() {
        val tree = Tree(items(), projects())
        val trash = deletedAt.keys.sortedBy { it.toString() }
        val ref = trash.pick() ?: return
        val together = trash.filterTo(HashSet()) { batch[it] == batch[ref] }
        var root = ref
        while (tree.up(root)?.let { it in together } == true) root = tree.up(root)!!

        fun under(key: Key): Boolean = key == root || tree.up(key)?.let { it in together && under(it) } == true
        val component = together.filterTo(HashSet()) { under(it) }
        val blockedByAncestor = generateSequence(tree.up(root)) { tree.up(it) }.any { tree.deleted(it) }
        val before = t.driver.raw()
        var result: RestoreResult? = null
        noting {
            result =
                planner.trash.restore(TrashRef(ref.id, ref.project))
        }
        if (blockedByAncestor) {
            assertTrue(result is RestoreResult.Blocked, "restore of $ref should be blocked, was $result")
            assertEquals(before, t.driver.raw(), "a blocked restore wrote")
            blocked++
            return
        }
        assertTrue(result is RestoreResult.Restored, "restore of $ref: $result")
        val after = Tree(items(), projects())
        val back =
            (component + together + trash).filterTo(HashSet()) { tree.deleted(it) && !after.deleted(it) }
        assertEquals(component, back, "restore of $ref brought back something else (batch $together)")
        // nothing but the delete flags of those rows changed
        val now = t.driver.raw()
        for (table in listOf("occurrence", "schedule", "time_entry", "day_setting", "settings")) {
            assertEquals(before.getValue(table), now.getValue(table), "restore changed $table")
        }
        for (table in listOf("item", "project")) {
            assertEquals(
                before.getValue(table).map { it - "deleted" },
                now.getValue(table).map { it - "deleted" },
                "restore changed more than the delete flag in $table",
            )
        }
        restores++
    }

    // ---------------- purge ----------------

    /** Items that have a finished time entry that was not itself deleted. */
    private fun loggedItems(): Set<String> =
        t.driver
            .table("time_entry")
            .filter { it["deleted"] == "0" && it["ended_at"] != null }
            .mapTo(HashSet()) { it.getValue("occurrence_id")!!.substringBeforeLast(':') }

    fun expected(): Expected {
        val items = items()
        val cutoff = t.clock.nowMs - MONTH

        fun old(key: Key) = key !in stubs && deletedAt[key]?.let { it <= cutoff } == true
        val oldStubItems = stubs.filterNot { it.project }.mapTo(HashSet()) { it.id }
        val going =
            items
                .filter { it["deleted"] == "1" && old(Key(it.getValue("id")!!)) }
                .mapTo(HashSet()) { it.getValue("id")!! }
        do {
            val held =
                items.filter { it["id"] !in going && it["id"] !in oldStubItems }.mapNotNullTo(HashSet()) { it["parent_id"] }
        } while (going.removeAll(held))
        // D57: what has logged time keeps its name; so does whatever a kept name hangs under
        val logged = loggedItems()
        val stubbed = going.filterTo(HashSet()) { it in logged }
        do {
            val parents =
                items
                    .filter { it["id"] in stubbed || it["id"] in oldStubItems }
                    .mapNotNull { it["parent_id"] }
                    .filter { it in going }
        } while (stubbed.addAll(parents))
        val erased = going - stubbed
        val stubRows = stubbed + oldStubItems
        val usedByWhole =
            items.filter { it["id"] !in erased && it["id"] !in stubRows }.mapNotNullTo(HashSet()) { it["project_id"] }
        val usedByStubs = items.filter { it["id"] in stubRows }.mapNotNullTo(HashSet()) { it["project_id"] }
        val (stubbedProjects, erasedProjects) =
            projects()
                .filter { it["deleted"] == "1" && it["id"] !in usedByWhole && old(Key(it.getValue("id")!!, true)) }
                .map { it.getValue("id")!! }
                .partition { it in usedByStubs }

        fun ofGone(table: String) =
            t.driver
                .table(table)
                .filter { it["item_id"] in going }
                .mapTo(HashSet()) { it.getValue("id")!! }
        return Expected(erased, erasedProjects.toSet(), ofGone("schedule"), ofGone("occurrence"), stubbed, stubbedProjects.toSet())
    }

    private fun stubState(): Raw {
        fun mine(
            id: String?,
            project: Boolean,
        ) = id != null && Key(id, project) in stubs
        return mapOf(
            "item" to items().filter { mine(it["id"], false) },
            "project" to projects().filter { mine(it["id"], true) },
            "occurrence" to t.driver.table("occurrence").filter { mine(it["item_id"], false) },
            "schedule" to t.driver.table("schedule").filter { mine(it["item_id"], false) },
            "change_log" to t.driver.table("change_log").filter { mine(it["entity_id"], it["entity"] == "project") },
            "field_clock" to t.driver.table("field_clock").filter { mine(it["entity_id"], it["entity"] == "project") },
        )
    }

    /** No later operation may change, bring back or lose a stub. */
    fun checkStubsUntouched() {
        if (stubs.isNotEmpty()) assertEquals(frozen, stubState(), "a stub was touched")
    }

    /** A stub is nowhere to be found, and Restore says it is gone and writes nothing. */
    private suspend fun checkStubsGone() {
        if (stubs.isEmpty()) return
        val before = t.driver.raw()
        val index = planner.trash.index()
        val listed = index.groups().flatMap { it.members }.map { Key(it.ref.id, it.ref.isProject) }
        assertEquals(emptyList(), listed.filter { it in stubs }, "a stub is in the trash")
        val deleted = PlanningStore(planner).loadDeleted(day(-400), day(400))
        val rows =
            deleted.data.items.map { it.id } +
                deleted.data.schedules.map { it.itemId } +
                deleted.data.occurrences.map { it.itemId }
        assertEquals(emptyList(), rows.filter { Key(it) in stubs }, "a stub is in Show deleted")
        for (key in stubs) {
            val ref = TrashRef(key.id, key.project)
            assertEquals(null, index.rootOf(ref), "$key")
            assertEquals(RestoreResult.Gone, planner.trash.restore(ref), "$key")
            if (key.project) assertEquals(null, planner.projects.get(key.id)) else assertEquals(null, planner.items.get(key.id))
        }
        assertEquals(before, t.driver.raw(), "restoring a stub wrote")
    }

    /** D57 said directly: whatever had logged time still has its name, type, parent and project name. */
    private suspend fun names(logged: Set<String>): Map<String, List<String?>> {
        val projectNames = projects().associate { it["id"] to it["name"] }
        val titles = planner.items.observeTitles().first()
        return items()
            .filter { it["id"] in logged }
            .associate {
                val id = it.getValue("id")!!
                id to listOf(titles[id], it["title"], it["kind"], it["parent_id"], it["project_id"], projectNames[it["project_id"]])
            }
    }

    /** Logged minutes from the raw time entries alone: per day, per item and in all. */
    fun rawMinutes(): Triple<Map<String, Long>, Map<String, Long>, Long> {
        val entries =
            t.driver.table("time_entry").filter { it["deleted"] == "0" && it["ended_at"] != null }.map {
                val (item, date) = it.getValue("occurrence_id")!!.let { id -> id.substringBeforeLast(':') to id.substringAfterLast(':') }
                Triple(item, date, it.getValue("ended_at")!!.toLong() - it.getValue("started_at")!!.toLong())
            }

        fun by(key: (Triple<String, String, Long>) -> String) =
            entries.groupBy(key).mapValues { (_, list) -> list.sumOf { it.third } / 60_000 }.filterValues { it > 0 }
        val perDay = by { it.second }
        return Triple(perDay, by { it.first }, perDay.values.sum())
    }

    /** Everything the screens show with both switches off. */
    suspend fun visible(): List<Any?> {
        val stats = planning.stats.summary(day(-400), day(400))
        val range = planning.calendar.range(day(-20), day(21))
        val days = (-20..20).map { planning.days.day(day(it)) } + planning.days.day(planner.today())
        return listOf(
            planner.items
                .observeAll()
                .first()
                .sortedBy { it.id },
            planner.projects.observeAll().first(),
            days,
            range,
            stats,
            planning.stats.streaks(),
            planning.backlog.observeTree().first(),
            planning.backlog.observeBacklog().first(),
            planner.timeEntries.observeRunning().first(),
        )
    }

    suspend fun checkMinutes() {
        val stats = planning.stats.summary(day(-400), day(400))
        val (perDay, perItem, total) = rawMinutes()
        // a running timer on a live item counts up to now; leave it out of the comparison by stopping it first
        assertEquals(
            perDay,
            stats.minutesByDay
                .filterValues { it > 0 }
                .mapKeys { it.key.toString() },
        )
        assertEquals(perItem, stats.minutesByItem.filterValues { it > 0 })
        assertEquals(total, stats.minutes)
    }

    suspend fun purgeAndCheck() {
        planner.timeEntries
            .observeRunning()
            .first()
            .forEach { planning.days.stopTimer(it.id) }
        val expected = expected()
        checkMinutes()
        val seen = visible()
        val minutes = rawMinutes()
        val logged = loggedItems()
        val named = names(logged)
        assertEquals(logged.size, named.size, "a row with logged time is already missing")
        val before = t.driver.raw()

        val result = planner.trash.purge()

        assertEquals(expected.items, result.items, "items erased")
        assertEquals(expected.projects, result.projects, "projects erased")
        assertEquals(expected.stubbedItems, result.stubbedItems, "items cut to stubs")
        assertEquals(expected.stubbedProjects, result.stubbedProjects, "projects cut to stubs")
        assertEquals(expected.schedules, result.schedules)
        assertEquals(expected.occurrences, result.occurrences)
        val after = t.driver.raw()
        val wanted = before.after(expected)
        for (table in ALL_TABLES) assertEquals(wanted.getValue(table), after.sorted().getValue(table), "purge: $table")
        assertEquals(named, names(logged), "a name with logged time was lost")
        assertEquals(minutes, rawMinutes())
        checkMinutes()
        assertEquals(seen, visible(), "what is on screen changed")
        checkReferences()
        assertEquals(PurgeResult(), planner.trash.purge(), "a second purge erased more")
        assertEquals(after, t.driver.raw(), "a second purge wrote")
        purged += result.items.size + result.projects.size
        stubbed += result.stubbedItems.size + result.stubbedProjects.size
        val cut = result.stubbedItems.map { Key(it) } + result.stubbedProjects.map { Key(it, true) }
        (result.items.map { Key(it) } + result.projects.map { Key(it, true) } + cut).forEach {
            deletedAt.remove(it)
            batch.remove(it)
        }
        stubs += cut
        checkStubsGone()
        frozen = stubState()
    }

    fun checkReferences() {
        val items = items().associateBy { it.getValue("id")!! }
        val projects = projects().associateBy { it.getValue("id")!! }
        items.values.forEach { row ->
            row["parent_id"]?.let { assertTrue(it in items, "${row["id"]} lost its parent $it") }
            row["project_id"]?.let { assertTrue(it in projects, "${row["id"]} lost its project $it") }
            if (row["deleted"] == "0") {
                row["parent_id"]?.let { assertEquals("0", items.getValue(it)["deleted"], "live ${row["id"]} under a deleted parent") }
                row["project_id"]?.let { assertEquals("0", projects.getValue(it)["deleted"], "live ${row["id"]} in a deleted project") }
            }
        }
        for (table in listOf("occurrence", "schedule")) {
            t.driver.table(table).forEach { assertTrue(it["item_id"] in items, "$table ${it["id"]} has no item") }
        }
    }
}

/** A driver that runs [onWrite] before every write statement. */
private class HookedDriver(
    private val real: SqlDriver,
    private val onWrite: (Int) -> Unit,
) : SqlDriver by real {
    var seen = 0
    var armed = false

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        if (armed) onWrite(++seen)
        return real.execute(identifier, sql, parameters, binders)
    }
}

/** The child process of the kill test: purges the file and dies, without any clean-up, at the given write statement. */
object TesterPurgeKill {
    @JvmStatic
    fun main(args: Array<String>) {
        val (file, killAt, now) = args
        val real = JvmDriverFactory(Path.of(file)).create()
        val driver =
            HookedDriver(real) {
                // inside the transaction (the driver drops idle connections): a tiny page cache, so that the unfinished
                // transaction has already reached the database file
                if (it == 1) real.execute(null, "PRAGMA cache_size = 1", 0)
                if (it == killAt.toInt()) Runtime.getRuntime().halt(137)
            }
        val planner = Planner(driver, TestClock(now.toLong()), { TimeZone.UTC }, context = EmptyCoroutineContext)
        driver.armed = true
        runBlocking { planner.trash.purge() }
        Runtime.getRuntime().halt(0)
    }
}

/** Tester (T-022): the only code that erases the user's data, attacked. */
class TesterTrashPurgeTest {
    private fun run(block: suspend () -> Unit) = runBlocking<Unit> { block() }

    @Test
    fun randomHistoriesEraseExactlyWhatTheOracleSaysAndNothingElseChanges() =
        run {
            var purged = 0
            var stubbed = 0
            var restores = 0
            var blocked = 0
            for (seed in 1L..60L) {
                val history = History(seed, imports = true)
                try {
                    repeat(160) { n ->
                        history.step()
                        history.checkReferences()
                        history.checkStubsUntouched()
                        if (n % 20 == 19) history.purgeAndCheck()
                    }
                    history.t.clock.nowMs += MONTH
                    history.purgeAndCheck()
                } catch (failure: Throwable) {
                    throw AssertionError("seed $seed: ${failure.message}", failure)
                }
                purged += history.purged
                stubbed += history.stubbed
                restores += history.restores
                blocked += history.blocked
            }
            println("purge fuzz: erased=$purged stubs=$stubbed restores=$restores blocked=$blocked")
            assertTrue(
                purged > 200 && stubbed > 100 && restores > 100 && blocked > 5,
                "too little reached: $purged $stubbed $restores $blocked",
            )
        }

    /** Two identical histories; one purges as it goes. From the screens they must never be told apart. */
    @Test
    fun aPurgedAndAnUnpurgedTwinStayIndistinguishableThroughLaterUse() =
        run {
            var purged = 0
            var stubbed = 0
            for (seed in 200L..230L) {
                val kept = History(seed, imports = false)
                val emptied = History(seed, imports = false)
                try {
                    repeat(150) { n ->
                        // the same draw in both; a restore would pick from different trashes, so both skip it then
                        val state = kept.random
                        check(state !== emptied.random)
                        kept.step()
                        emptied.step()
                        if (n % 10 == 9) {
                            val result = emptied.planner.trash.purge()
                            emptied.purged += result.items.size
                            emptied.stubbed += result.stubbedItems.size
                            // forget in both what the purge took, so that later restores draw from the same rows
                            val left = emptied.items().map { it["id"] }.toSet()
                            val leftProjects = emptied.projects().map { it["id"] }.toSet()
                            // a stub can no longer be restored either (D57), while the twin still could
                            val cut = result.stubbedItems.map { Key(it) } + result.stubbedProjects.map { Key(it, true) }
                            val gone =
                                kept.deletedAt.keys.filter {
                                    it in cut || if (it.project) it.id !in leftProjects else it.id !in left
                                }
                            gone.forEach {
                                kept.deletedAt.remove(it)
                                emptied.deletedAt.remove(it)
                            }
                            assertEquals(kept.visible(), emptied.visible(), "step $n")
                        }
                    }
                    assertEquals(kept.visible(), emptied.visible(), "end")
                    assertEquals(kept.rawMinutes(), emptied.rawMinutes())
                } catch (failure: Throwable) {
                    throw AssertionError("seed $seed: ${failure.message}", failure)
                }
                purged += emptied.purged
                stubbed += emptied.stubbed
            }
            println("twin fuzz: items erased=$purged stubbed=$stubbed")
            assertTrue(purged > 100 && stubbed > 30, "too little reached: $purged $stubbed")
        }

    // ------------------------------------------------ age and clocks -------------------------------------------------

    private suspend fun deletedTask(t: TestPlanner): String {
        t.planner.items.create(Item("x", ItemKind.TASK, "x", sortKey = "V"))
        t.planner.items.delete("x")
        return "x"
    }

    @Test
    fun thirtyDaysAreCountedInElapsedTimeWhateverTheZoneOrDaylightSaving() =
        run {
            // deletes around the DST changes of March and October 2027 and around midnight and day start
            val instants =
                listOf(
                    "2027-02-26T01:59:59Z",
                    "2027-03-14T06:59:59Z",
                    "2027-03-28T00:59:59Z",
                    "2027-10-05T23:59:59Z",
                    "2027-10-31T01:00:00Z",
                ).map {
                    kotlin.time.Instant
                        .parse(it)
                        .toEpochMilliseconds()
                }
            for (at in instants) {
                val t = TestPlanner("a", TestClock(at))
                deletedTask(t)
                t.clock.nowMs = at + MONTH - 60_000 // 29 days 23:59
                assertEquals(PurgeResult(), t.planner.trash.purge(), "$at")
                t.clock.nowMs = at + MONTH - 1
                assertEquals(PurgeResult(), t.planner.trash.purge(), "$at")
                t.clock.nowMs = at + MONTH
                assertEquals(
                    setOf("x"),
                    t.planner.trash
                        .purge()
                        .items,
                    "$at",
                )
            }
        }

    @Test
    fun aClockSetBackKeepsEverythingAndADeleteStampedInTheFutureIsKeptLonger() =
        run {
            val t = TestPlanner("a")
            val start = t.clock.nowMs
            deletedTask(t)
            t.clock.nowMs = start - 90 * DAY
            assertEquals(PurgeResult(), t.planner.trash.purge())

            // the clock runs 200 days ahead for one delete, then is corrected
            t.planner.items.create(Item("y", ItemKind.TASK, "y", sortKey = "W"))
            t.clock.nowMs = start + 200 * DAY
            t.planner.items.delete("y")
            t.clock.nowMs = start + 40 * DAY
            assertEquals(
                setOf("x"),
                t.planner.trash
                    .purge()
                    .items,
                "y is stamped in the future and stays",
            )
            t.clock.nowMs = start + 229 * DAY
            assertEquals(PurgeResult(), t.planner.trash.purge())
            t.clock.nowMs = start + 230 * DAY
            assertEquals(
                setOf("y"),
                t.planner.trash
                    .purge()
                    .items,
            )
        }

    @Test
    fun aDeleteMadeAfterAClockWasSetBackIsNeverStampedOlderThanTheLastWrite() =
        run {
            val t = TestPlanner("a")
            val start = t.clock.nowMs
            t.planner.items.create(Item("x", ItemKind.TASK, "x", sortKey = "V"))
            t.clock.nowMs = start - 500 * DAY
            t.planner.items.delete("x")
            t.clock.nowMs = start + MONTH - DAY
            assertEquals(PurgeResult(), t.planner.trash.purge())
        }

    @Test
    fun brokenDeleteTimesKeepTheRow() =
        run {
            val broken =
                listOf(
                    "UPDATE field_clock SET hlc = 'garbage' WHERE field = 'deleted'",
                    "UPDATE field_clock SET hlc = '' WHERE field = 'deleted'",
                    "UPDATE field_clock SET hlc = '000000000000000-00000-a' WHERE field = 'deleted'",
                    "UPDATE field_clock SET hlc = '999999999999999-00000-a' WHERE field = 'deleted'",
                    "UPDATE field_clock SET hlc = 'abcdefghijklmno-00000-a' WHERE field = 'deleted'",
                    "UPDATE field_clock SET value_json = 'false' WHERE field = 'deleted'",
                    "DELETE FROM field_clock WHERE field = 'deleted'",
                )
            for (statement in broken) {
                val t = TestPlanner("a")
                deletedTask(t)
                t.driver.exec(statement)
                t.clock.nowMs += 100 * DAY
                val before = t.driver.raw()
                assertEquals(PurgeResult(), t.planner.trash.purge(), statement)
                assertEquals(before, t.driver.raw(), statement)
            }
        }

    // ------------------------------------------------ failure and kill ----------------------------------------------

    /** A project with habit, subtasks, lines, rules and logged time, all deleted over 30 days ago, plus a live task. */
    private suspend fun fill(planner: Planner) {
        val planning = Planning(planner)
        planner.projects.create(Project("p", "P", sortKey = "V"))
        planner.items.create(Item("live", ItemKind.TASK, "live", sortKey = "A"))
        planning.backlog.addToDay("live", THU)
        planning.timeLog.logTime("live", THU, 3)
        for (n in 1..12) {
            planner.items.create(Item("t$n", ItemKind.TASK, "t$n".padEnd(400, '.'), projectId = "p", sortKey = "B$n"))
            planner.items.create(Item("u$n", ItemKind.TASK, "u$n".padEnd(400, '.'), parentId = "t$n", sortKey = "C$n"))
            planner.items.create(Item("h$n", ItemKind.HABIT, "h$n".padEnd(400, '.'), projectId = "p", sortKey = "D$n"))
            planner.schedules.create(Schedule("s$n", "h$n", Recurrence.Daily, THU))
            planning.backlog.addToDay("t$n", THU)
            planning.backlog.addToDay("u$n", THU)
            planning.days.setStatus("h$n", THU, OccurrenceStatus.DONE)
            planning.timeLog.logTime("u$n", THU, n)
        }
        planner.projects.delete("p")
    }

    /** The whole job on [fill]: the 12 habits (no time) erased, the 24 tasks and the project cut to stubs (D57). */
    private fun assertWholeJob(
        result: PurgeResult,
        driver: SqlDriver,
        before: Raw,
        message: String,
    ) {
        fun ids(
            raw: Raw,
            table: String,
            vararg first: Char,
        ) = raw.getValue(table).filter { it["title"]?.first() in first.toList() }.mapTo(HashSet()) { it.getValue("id")!! }
        val habits = ids(before, "item", 'h')
        val tasks = ids(before, "item", 't', 'u')
        assertEquals(12, habits.size)
        assertEquals(24, tasks.size)
        val project =
            before
                .getValue("project")
                .single()
                .getValue("id")!!
        assertEquals(habits, result.items, message)
        assertEquals(emptySet(), result.projects, message)
        assertEquals(tasks, result.stubbedItems, message)
        assertEquals(setOf(project), result.stubbedProjects, message)
        val expected = Expected(habits, emptySet(), result.schedules, result.occurrences, tasks, setOf(project))
        assertEquals(12, expected.schedules.size, message)
        assertEquals(36, expected.occurrences.size, message)
        val after = driver.raw().sorted()
        val wanted = before.after(expected)
        for (table in ALL_TABLES) assertEquals(wanted.getValue(table), after.getValue(table), "$message: $table")
    }

    @Test
    fun aFailureAtAnyWriteStatementErasesNothingAndTheAppGoesOnWorking() =
        run {
            var failAt = 0
            var reached = 0
            do {
                failAt++
                val real = TestPlanner("a").driver
                val driver = HookedDriver(real) { if (it == failAt) error("injected") }
                val clock = TestClock(TestPlanner.START_MS)
                var n = 0
                val planner =
                    Planner(driver, clock, { TimeZone.UTC }, ids = { "id-${++n}" }, context = EmptyCoroutineContext)
                fill(planner)
                clock.nowMs += 31 * DAY
                val before = real.raw()
                driver.armed = true
                val outcome = runCatching { planner.trash.purge() }
                driver.armed = false
                if (outcome.isFailure) {
                    reached = failAt
                    assertEquals(before, real.raw(), "statement $failAt left something erased")
                    // still usable, and the next try does the whole job
                    planner.items.update("live") { it.copy(title = "still writes") }
                    val next = real.raw()
                    assertWholeJob(planner.trash.purge(), real, next, "statement $failAt")
                }
                // every third statement is enough past the first stretch: the statements repeat per row
                if (failAt > 30) failAt += 6
            } while (outcome.isFailure)
            assertTrue(reached > 100, "only $reached write statements were failed")
        }

    @Test
    fun aProcessKilledInTheMiddleOfAPurgeLeavesTheDatabaseAsItWas() =
        run {
            val dir = Files.createTempDirectory("purge-kill")
            val original = dir.resolve("original.db")
            val clock = TestClock(TestPlanner.START_MS)
            JvmDriverFactory(original).create().let { driver ->
                fill(Planner(driver, clock, { TimeZone.UTC }, context = EmptyCoroutineContext))
                driver.close()
            }
            val later = clock.nowMs + 31 * DAY
            val whole = readAll(original)
            var killed = 0
            var spilled = 0
            for (killAt in listOf(1, 2, 3, 10, 40, 90, 150, 190, 220, 260, 300, 330)) {
                val file = dir.resolve("kill-$killAt.db")
                Files.copy(original, file)
                val process =
                    ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        TesterPurgeKill::class.java.name,
                        file.toString(),
                        "$killAt",
                        "$later",
                    ).inheritIO().start()
                val code = process.waitFor()
                if (code != 137) continue
                killed++
                if (!Files.readAllBytes(file).contentEquals(Files.readAllBytes(original))) spilled++
                val after = readAll(file)
                // meta.last_hlc may not move either: the purge ticks no clock
                assertEquals(whole, after, "killed at statement $killAt")
                JvmDriverFactory(file).create().let { driver ->
                    assertEquals("ok", driver.strings("PRAGMA integrity_check").single()["0"])
                    val planner = Planner(driver, TestClock(later), { TimeZone.UTC }, context = EmptyCoroutineContext)
                    assertWholeJob(planner.trash.purge(), driver, after, "after the kill at $killAt")
                    driver.close()
                }
            }
            println("kill test: killed=$killed, database file half written in $spilled of them")
            assertTrue(killed >= 6, "only $killed kills happened")
            assertTrue(spilled > 0, "no kill left a half-written file, so recovery was not exercised")
        }

    private fun readAll(file: Path): Raw {
        val driver = JvmDriverFactory(file).create()
        try {
            return driver.raw()
        } finally {
            driver.close()
        }
    }

    // ------------------------------------------------ after the purge -----------------------------------------------

    @Test
    fun importingAnErasedExternalIdAgainAddsItAfreshAndOnlyOnce() =
        run {
            val t = TestPlanner("a")
            val planning = Planning(t.planner)
            val file =
                ImportFile(
                    listOf(
                        ImportProject("P", "P", tasks = listOf(ImportTask("A", "A", subtasks = listOf(ImportTask("B", "B"))))),
                    ),
                )
            planning.importer.apply(file)
            val project =
                t.driver
                    .table("project")
                    .single()
                    .getValue("id")!!
            val old = t.driver.table("item").mapTo(HashSet()) { it.getValue("id")!! }
            planning.backlog.addToDay(old.first(), THU)
            t.planner.projects.delete(project)
            t.clock.nowMs += 31 * DAY
            assertEquals(
                old,
                t.planner.trash
                    .purge()
                    .items,
            )
            assertEquals(emptyList(), t.driver.table("project"))

            val summary = planning.importer.preview(file)
            assertEquals(1, summary.projectsAdded)
            assertEquals(2, summary.tasksAdded)
            assertEquals(0, summary.tasksRestored + summary.projectsRestored)
            planning.importer.apply(file)
            assertTrue(planning.importer.apply(file).changesNothing)
            val items = t.driver.table("item")
            assertEquals(listOf("A", "B"), items.map { it["external_id"] }.sortedBy { it })
            assertTrue(items.none { it["id"] in old })
            assertTrue(t.driver.table("change_log").none { it["entity_id"] in old + project })
            assertTrue(t.driver.table("field_clock").none { it["entity_id"] in old + project })
        }

    @Test
    fun aDeviceThatOnlyEverWroteItselfStaysSingleAcrossRestarts() =
        run {
            val file = Files.createTempDirectory("single").resolve("planner.db")
            val clock = TestClock(TestPlanner.START_MS)
            var driver = JvmDriverFactory(file).create()
            var planner = Planner(driver, clock, { TimeZone.UTC }, context = EmptyCoroutineContext)
            planner.items.create(Item("x", ItemKind.TASK, "x", sortKey = "V"))
            val device = planner.writer.deviceId
            driver.close()
            repeat(3) {
                driver = JvmDriverFactory(file).create()
                planner = Planner(driver, clock, { TimeZone.UTC }, context = EmptyCoroutineContext)
                assertEquals(device, planner.writer.deviceId)
                planner.items.update("x") { it.copy(title = "x$it") }
                driver.close()
            }
            driver = JvmDriverFactory(file).create()
            planner = Planner(driver, clock, { TimeZone.UTC }, context = EmptyCoroutineContext)
            planner.items.delete("x")
            clock.nowMs += 31 * DAY
            assertEquals(setOf("x"), planner.trash.purge().items)
            driver.close()
        }

    @Test
    fun nothingIsErasedWhenTheStoredDeviceDiffersOrAPeerIsKnown() =
        run {
            val t = TestPlanner("a")
            deletedTask(t)
            t.clock.nowMs += 31 * DAY
            t.driver.exec("UPDATE meta SET device_id = 'someone-else'")
            assertEquals(PurgeResult(), t.planner.trash.purge())
            t.driver.exec("UPDATE meta SET device_id = 'a'")
            t.driver.exec("INSERT INTO peer_cursor(device_id, seq) VALUES ('b', 1)")
            assertEquals(PurgeResult(), t.planner.trash.purge())
        }

    /** A purge that had already failed, or that had nothing to do, must not move the clock backwards. */
    @Test
    fun aPurgeNeverMovesTheStoredClockBackwards() =
        run {
            val t = TestPlanner("a")
            deletedTask(t)
            val stored = t.driver.table("meta")
            t.clock.nowMs -= 400 * DAY
            assertEquals(PurgeResult(), t.planner.trash.purge())
            assertEquals(stored, t.driver.table("meta"))
            assertFails { check(t.driver.table("meta").single()["last_hlc"] == null) }
        }
}
