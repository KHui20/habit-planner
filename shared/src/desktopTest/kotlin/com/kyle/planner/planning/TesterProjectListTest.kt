@file:Suppress(
    "MaxLineLength",
    "LargeClass",
    "LongMethod",
    "FunctionNaming",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
    "NestedBlockDepth",
    "SwallowedException",
    "ForEachOnRange",
)

package com.kyle.planner.planning

import com.kyle.planner.data.JvmDriverFactory
import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.ProjectContents
import com.kyle.planner.sync.Change
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.FileDevicePrefs
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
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
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

private val THU = LocalDate(2026, 12, 24)

private fun d(offset: Int) = THU.plus(offset, DateTimeUnit.DAY)

/** Every table that holds the user's data. */
private val DATA_TABLES = listOf("project", "item", "schedule", "occurrence", "time_entry", "day_setting", "settings")
private val ALL_TABLES = DATA_TABLES + listOf("change_log", "field_clock", "meta", "peer_cursor")

/** What schema v3 (T-017) added; NULL on every row that was there before. */
private val V3_COLUMNS =
    mapOf(
        "project" to setOf("external_id", "notes"),
        "item" to setOf("external_id", "done_override", "reminder_minutes_before"),
    )

/** What schema v4 added (T-036): NULL on every row of an upgraded database. */
private val V4_COLUMNS =
    mapOf(
        "schedule" to setOf("title", "notes", "default_start_time", "default_minutes", "reminder_minutes_before", "target_minutes"),
        "occurrence" to setOf("title", "notes", "reminder_minutes_before", "target_minutes"),
    )

private fun TestPlanner.snapshot(tables: List<String> = ALL_TABLES): Map<String, List<List<String?>>> = tables.associateWith { rows(it) }

/** What a second device would see: the data tables and the per-field winners (not the device's own meta/log order). */
private fun TestPlanner.replicated() = snapshot(DATA_TABLES + "field_clock")

private class Fail : RuntimeException("injected")

/**
 * Tester (T-018): project delete, reorder, rename/recolour and device preferences, attacked at the data level.
 */
class TesterProjectListTest {
    // ------------------------------------------------ Kyle's existing data -------------------------------------------

    private fun goldenCopy(): Path {
        val bytes = assertNotNull(javaClass.classLoader.getResource("golden/v2/planner.db")).readBytes()
        return Files.createTempDirectory("tester018").resolve("planner.db").also { Files.write(it, bytes) }
    }

    /** Every row of every table as column -> value, read without going through the app. */
    private fun rawRows(file: Path): Map<String, List<Map<String, String?>>> =
        java.sql.DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            val statement = connection.createStatement()
            val tables = mutableListOf<String>()
            statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").use {
                while (it.next()) tables += it.getString(1)
            }
            tables.associateWith { table ->
                statement.executeQuery("SELECT * FROM $table ORDER BY rowid").use { result ->
                    val names = (1..result.metaData.columnCount).map { result.metaData.getColumnName(it) }
                    val rows = mutableListOf<Map<String, String?>>()
                    while (result.next()) rows += names.associateWith { result.getString(it) }
                    rows
                }
            }
        }

    private fun openFile(
        file: Path,
        clock: TestClock = TestClock(TestPlanner.START_MS),
    ): Pair<app.cash.sqldelight.db.SqlDriver, AppEnv> {
        val driver = JvmDriverFactory(file).create()
        var next = 0
        val planner = Planner(driver, clock, { TimeZone.UTC }, ids = { "t-${++next}" }, context = EmptyCoroutineContext)
        return driver to AppEnv(planner, { TimeZone.UTC })
    }

    @Test
    fun aPopulated011DatabaseIsOpenedAndReadWithoutASingleByteChanging() =
        runBlocking {
            // the 0.1.1 (v2) file is upgraded once; from then on opening and reading must not write (schema v4)
            val file = goldenCopy()
            val released = Files.readAllBytes(file)
            val oldRows = rawRows(file)
            JvmDriverFactory(file).create().close()
            val backup = file.resolveSibling("planner.db.bak-v2")
            assertContentEquals(released, Files.readAllBytes(backup), "the backup is the untouched 0.1.1 file")
            val upgraded = rawRows(file)
            assertEquals(oldRows.keys, upgraded.keys)
            for ((table, rows) in oldRows) {
                val added = V3_COLUMNS[table].orEmpty() + V4_COLUMNS[table].orEmpty()
                val now = upgraded.getValue(table)
                assertEquals(rows, now.map { it - added }, "$table: an old row or value changed")
                assertTrue(now.all { row -> added.all { it in row && row[it] == null } }, "$table: a new column is not NULL")
            }
            val original = Files.readAllBytes(file)
            val (driver, env) = openFile(file)
            env.planning.days.day(THU)
            env.planning.backlog
                .observeTree()
                .first()
            env.planning.stats.summary(d(-30), d(30))
            env.planning.stats.streaks()
            env.planner.projects
                .observeAll()
                .first()
                .forEach { env.planner.projects.contents(it.id) }
            driver.close()
            assertContentEquals(original, Files.readAllBytes(file), "opening and reading must not write")
            assertEquals(
                listOf("planner.db", "planner.db.bak-v2"),
                Files.list(file.parent).use { s -> s.map { it.fileName.toString() }.sorted().toList() },
                "only the upgrade's backup: no second backup, no marker, no journal left behind",
            )
            assertContentEquals(released, Files.readAllBytes(backup), "the backup is not rewritten by a later open")
        }

    @Test
    fun deletingAProjectInThe011DatabaseOnlyTombstonesItsOwnRowsAndKeepsEveryMinute() =
        runBlocking {
            val file = goldenCopy()
            val clock = TestClock(TestPlanner.START_MS)
            val (driver, env) = openFile(file, clock)
            val planner = env.planner
            // Home holds move > boxes > tape (tape was done on Monday); give its subtask logged time first.
            env.planning.timeLog.logTime("tape", d(-3), 17)
            env.planning.timeLog.logTime("report", THU, 5)

            fun dump(table: String): Map<String, String> =
                driver
                    .executeQuery(null, "SELECT * FROM $table", { cursor ->
                        val out = mutableMapOf<String, String>()
                        while (cursor.next().value) {
                            val row = (0 until 20).map { i -> runCatching { cursor.getString(i) }.getOrNull() }
                            out[row[0] + if (table == "settings") "" else ""] = row.joinToString("|")
                        }
                        app.cash.sqldelight.db.QueryResult
                            .Value(out)
                    }, 0)
                    .value
            val before = DATA_TABLES.associateWith { dump(it) }
            val week = env.planning.stats.summary(d(-30), d(30))
            val streaks = env.planning.stats.streaks()
            assertEquals(ProjectContents(3, 0), planner.projects.contents("home"))

            planner.projects.delete("home")

            val after = DATA_TABLES.associateWith { dump(it) }
            for (table in DATA_TABLES) {
                assertEquals(
                    before.getValue(table).keys,
                    after.getValue(table).keys,
                    "$table: no row added or removed",
                )
            }
            for (table in DATA_TABLES - "project" - "item") assertEquals(before[table], after[table], "$table is untouched")
            assertEquals(
                setOf("home"),
                before
                    .getValue("project")
                    .keys
                    .filter { before["project"]!![it] != after["project"]!![it] }
                    .toSet(),
            )
            assertEquals(
                setOf("move", "boxes", "tape"),
                before
                    .getValue("item")
                    .keys
                    .filter { before["item"]!![it] != after["item"]!![it] }
                    .toSet(),
            )
            val later = env.planning.stats.summary(d(-30), d(30))
            assertEquals(week.minutesByDay, later.minutesByDay)
            assertEquals(week.minutesByItem, later.minutesByItem)
            assertEquals(17L, later.minutesByItem["tape"])
            assertEquals(streaks, env.planning.stats.streaks())
            driver.close()

            // and it is still so after a restart
            val (driver2, env2) = openFile(file, clock)
            assertEquals(
                week.minutesByItem,
                env2.planning.stats
                    .summary(d(-30), d(30))
                    .minutesByItem,
            )
            assertNull(env2.planner.projects.get("home"))
            assertNull(env2.planner.items.get("tape"))
            assertNotNull(env2.planner.items.get("report"))
            driver2.close()
        }

    // ------------------------------------------------ delete, rich scenario ------------------------------------------

    private class Rich {
        val t = TestPlanner("a")
        val env = AppEnv(t.planner)

        suspend fun add(
            title: String,
            project: String?,
            date: LocalDate = THU,
            kind: ItemKind = ItemKind.TASK,
            start: String = "",
            minutes: String = "",
            onDay: Boolean = true,
        ): Item =
            Commands.quickAdd(
                env,
                QuickAddDraft(
                    title = title,
                    kind = kind,
                    projectId = project,
                    placeOnDay = onDay,
                    start = start,
                    minutes = minutes,
                    repeat = RepeatDraft(if (kind == ItemKind.HABIT) RepeatKind.DAILY else RepeatKind.NONE),
                ),
                date,
            )

        suspend fun project(
            id: String,
            key: String,
        ) = env.planner.projects.create(Project(id, id, sortKey = key))

        suspend fun day(date: LocalDate) =
            env.planning.days
                .day(date)
                .lines
                .map { listOf(it.item.title, it.start, it.startDayOffset, it.status) }

        suspend fun summary() = env.planning.stats.summary(d(-30), d(30))
    }

    @Test
    fun aDeepTreeWithHabitsMovedPushedAndRunningLinesGoesWholeAndNothingElseMoves() =
        runBlocking {
            val r = Rich()
            r.project("p", "a")
            r.project("q", "b")
            val env = r.env
            // five levels, subtasks without a project of their own
            val root = r.add("P root", "p", onDay = false)
            var parent = root
            val chain = (1..5).map { level -> Commands.addSubtask(env, parent, "P level $level").also { parent = it } }
            env.planning.backlog.addToDay(chain.last().id, d(-2))
            env.planning.days.setStatus(chain.last().id, d(-2), OccurrenceStatus.DONE)
            env.planning.timeLog.logTime(chain.last().id, d(-2), 11)
            // a habit with history, moved and skipped days
            val habit = r.add("P habit", "p", d(-5), ItemKind.HABIT, "07:00", "20")
            (-5..-3).forEach { env.planning.days.setStatus(habit.id, d(it), OccurrenceStatus.DONE) }
            env.planning.timeLog.logTime(habit.id, d(-4), 20)
            env.planning.days.setStatus(habit.id, d(-2), OccurrenceStatus.SKIPPED)
            // a moved P line that pushes an outside line, and an outside moved line that pushes a P line
            val pMoved = r.add("P moved", "p", d(1), start = "09:00", minutes = "60")
            r.add("Q pushed", "q", d(2), start = "09:30", minutes = "30")
            env.planning.days.moveToDate(pMoved.id, d(1), d(2))
            r.add("P pushed", "p", d(4), start = "13:00", minutes = "30")
            val qMoved = r.add("Q moved", "q", d(3), start = "13:00", minutes = "60")
            env.planning.days.moveToDate(qMoved.id, d(3), d(4))
            val qHabit = r.add("Q habit", "q", d(-3), ItemKind.HABIT)
            env.planning.days.setStatus(qHabit.id, d(-1), OccurrenceStatus.DONE)
            env.planning.timeLog.logTime(qHabit.id, d(-1), 9)
            r.add("Inbox task", null, THU, start = "18:00", minutes = "15")
            // a timer running on the deepest subtask
            env.planning.backlog.addToDay(chain.last().id, THU)
            env.planning.days.startTimer(chain.last().id, THU)
            r.t.clock.nowMs += 13 * MINUTE

            val days = (-6..7).associate { it to r.day(d(it)) }
            val minutes = r.summary()
            val streaks = env.planning.stats.streaks()
            val before = r.t.snapshot()
            assertEquals(ProjectContents(tasks = 8, habits = 1), env.planner.projects.contents("p"))

            env.planner.projects.delete("p")

            val after = r.t.snapshot()
            // only tombstones and the running timer's end
            for (table in listOf("schedule", "occurrence", "day_setting", "settings")) assertEquals(before[table], after[table], table)
            for (table in listOf("project", "item", "time_entry")) assertEquals(before[table]!!.size, after[table]!!.size, "$table rows")
            assertEquals(1, (before["time_entry"]!! - after["time_entry"]!!.toSet()).size, "only the running entry changed")
            assertTrue(after["change_log"]!!.containsAll(before["change_log"]!!), "the change log only grows")
            val written =
                env.planner.changes
                    .all()
                    .takeLast(after["change_log"]!!.size - before["change_log"]!!.size)
            assertEquals(setOf("deleted", "endedAt"), written.map { it.key.field }.toSet())
            assertEquals(1, written.count { it.key.field == "endedAt" })
            assertEquals(1 + 9, written.count { it.key.field == "deleted" }, "the project and each item once")

            val names = (listOf("P root", "P habit", "P moved", "P pushed") + (1..5).map { "P level $it" }).toSet()
            for (offset in -6..7) {
                assertEquals(
                    days.getValue(offset).filterNot { it[0] in names },
                    r.day(d(offset)),
                    "day $offset: outside lines keep their times",
                )
            }
            assertEquals(minutes.minutesByDay, r.summary().minutesByDay)
            assertEquals(minutes.minutesByItem, r.summary().minutesByItem)
            assertEquals(11L + 13L, r.summary().minutesByItem[chain.last().id])
            assertEquals(streaks - habit.id, env.planning.stats.streaks())
            r.t.clock.nowMs += 5 * HOUR
            assertEquals(minutes.minutesByItem, r.summary().minutesByItem, "the timer is really stopped")
            // undoing the outside move still works although it had pushed a deleted line
            assertTrue(env.planning.days.undoMove(qMoved.id, d(3)))

            // deleting again, or deleting something that never was, writes nothing
            val settled = r.t.snapshot()
            env.planner.projects.delete("p")
            env.planner.projects.delete("no-such-project")
            assertEquals(settled.minus("meta"), r.t.snapshot().minus("meta"))
        }

    @Test
    fun aDeleteThatFailsPartWayLeavesNothingBehind() =
        runBlocking {
            var armed = false
            var left = 0
            val clock = TestClock(TestPlanner.START_MS)
            val t = TestPlanner("a", clock)
            var next = 0
            val planner =
                Planner(t.driver, clock, { TimeZone.UTC }, ids = {
                    if (armed && left-- == 0) throw Fail()
                    "x-${++next}"
                }, context = EmptyCoroutineContext)
            val env = AppEnv(planner)
            planner.projects.create(Project("p", "P", sortKey = "a"))
            val one = Commands.quickAdd(env, QuickAddDraft(title = "One", projectId = "p"), THU)
            val sub = Commands.addSubtask(env, one, "Sub")
            Commands.quickAdd(env, QuickAddDraft(title = "Two", projectId = "p"), THU)
            env.planning.backlog.addToDay(sub.id, THU)
            env.planning.days.startTimer(sub.id, THU)
            val before = t.snapshot()
            val logged = env.planner.changes.all()

            // project tombstone + 3 item tombstones + 1 timer stop = 5 changes: fail before each of them
            for (failAt in 0 until 5) {
                left = failAt
                armed = true
                assertFailsWith<Fail> { planner.projects.delete("p") }
                armed = false
                assertEquals(before, t.snapshot(), "failed at change $failAt: must be all or nothing")
            }

            left = Int.MAX_VALUE
            armed = true
            planner.projects.delete("p")
            assertEquals(5, planner.changes.all().size - logged.size)
        }

    // ------------------------------------------------ replicas --------------------------------------------------------

    private class Device(
        name: String,
        val clock: TestClock,
    ) {
        val t = TestPlanner(name, clock)
        val env = AppEnv(t.planner)

        suspend fun live(): List<Item> =
            env.planner.items
                .observeAll()
                .first()

        suspend fun projects(): List<Project> =
            env.planner.projects
                .observeAll()
                .first()

        suspend fun summary() = env.planning.stats.summary(d(-10), d(10))
    }

    /** One random user action; refusals (moved lines and the like) are part of normal use and ignored. */
    private suspend fun act(
        device: Device,
        random: Random,
        deletes: Boolean,
    ) {
        val env = device.env
        val items = device.live()
        val projects = device.projects()
        val item = items.randomOrNull(random)
        val project = projects.randomOrNull(random)
        val date = d(random.nextInt(-3, 4))
        device.clock.nowMs += random.nextLong(0, 3) * MINUTE
        try {
            when (random.nextInt(if (deletes) 13 else 11)) {
                0 ->
                    project?.let {
                        val kind = if (random.nextInt(4) == 0) ItemKind.HABIT else ItemKind.TASK
                        Commands.quickAdd(
                            env,
                            QuickAddDraft(
                                title = "i${random.nextInt(100)}",
                                kind = kind,
                                projectId = it.id.takeIf { random.nextInt(5) > 0 },
                                placeOnDay = random.nextBoolean(),
                                start = if (random.nextBoolean()) "${random.nextInt(8, 20)}:00".padStart(5, '0') else "",
                                repeat = RepeatDraft(if (kind == ItemKind.HABIT) RepeatKind.DAILY else RepeatKind.NONE),
                            ),
                            date,
                        )
                    }
                1 -> item?.let { Commands.addSubtask(env, it, "s${random.nextInt(100)}") }
                2 -> item?.let { env.planning.backlog.addToDay(it.id, date) }
                3 -> item?.let { env.planning.timeLog.logTime(it.id, date, random.nextInt(1, 90)) }
                4 -> item?.let { env.planning.days.startTimer(it.id, date) }
                5 -> item?.let { env.planning.days.moveToDate(it.id, date, date.plus(1, DateTimeUnit.DAY)) }
                6 -> item?.let { env.planning.days.setStatus(it.id, date, OccurrenceStatus.DONE) }
                7 -> project?.let { Commands.moveProject(env, it.id, random.nextInt(projects.size)) }
                8 -> project?.let { Commands.editProject(env, it.id, "n${random.nextInt(100)}", random.nextLong(0, 0xFFFFFFFF)) }
                9 -> item?.let { env.planning.days.setStatus(it.id, date, OccurrenceStatus.SKIPPED) }
                10 -> Commands.createProject(env, "new${random.nextInt(100)}")
                11 -> item?.let { env.planner.items.delete(it.id) }
                12 -> project?.let { env.planner.projects.delete(it.id) }
            }
        } catch (refused: IllegalArgumentException) {
            // refused by a validator
        } catch (refused: IllegalStateException) {
            // refused (moved line)
        }
    }

    private suspend fun deliver(
        from: Device,
        to: Device,
        random: Random,
    ) {
        val all =
            from.env.planner.changes
                .all()
        val shuffled = (all + all.filter { random.nextInt(5) == 0 }).shuffled(random)
        var rest: List<Change> = shuffled
        while (rest.isNotEmpty()) {
            val size = random.nextInt(1, rest.size + 1)
            to.env.planner.writer
                .applyRemote(rest.take(size))
            rest = rest.drop(size)
        }
    }

    @Test
    fun projectDeletesMixedWithOtherEditsConvergeOnBothReplicas() =
        runBlocking {
            var deletedWithMinutes = 0
            checkAll(PropTestConfig(seed = 20_261_223L, iterations = 250), Arb.long(0L, 1_000_000L)) { seed ->
                val random = Random(seed)
                val a = Device("a", TestClock(TestPlanner.START_MS))
                val b = Device("b", TestClock(TestPlanner.START_MS))
                repeat(3) { Commands.createProject(a.env, "P$it") }
                repeat(18) { act(a, random, deletes = false) }
                deliver(a, b, random)
                // both edit while apart; A deletes a project (and maybe more)
                repeat(10) { act(a, random, deletes = true) }
                repeat(10) { act(b, random, deletes = random.nextInt(4) == 0) }
                a.projects().randomOrNull(random)?.let { victim ->
                    // on one device a project delete never changes a logged minute
                    a.clock.nowMs += MINUTE
                    val before = a.summary()
                    a.env.planner.projects
                        .delete(victim.id)
                    val after = a.summary()
                    assertEquals(before.minutesByDay, after.minutesByDay, "seed $seed")
                    assertEquals(before.minutesByItem, after.minutesByItem, "seed $seed")
                    if (before.minutes > 0) deletedWithMinutes++
                }
                a.clock.nowMs += HOUR
                b.clock.nowMs = a.clock.nowMs
                repeat(3) {
                    deliver(a, b, random)
                    deliver(b, a, random)
                }
                assertEquals(a.t.replicated(), b.t.replicated(), "seed $seed")
                assertEquals(a.summary(), b.summary(), "seed $seed")
                assertEquals(
                    a.env.planning.backlog
                        .observeTree()
                        .first(),
                    b.env.planning.backlog
                        .observeTree()
                        .first(),
                    "seed $seed",
                )
                // idempotent
                val settled = b.t.replicated()
                deliver(a, b, random)
                assertEquals(settled, b.t.replicated(), "seed $seed")
            }
            assertTrue(deletedWithMinutes > 100, "the run must exercise deletes with logged time: $deletedWithMinutes")
        }

    // ------------------------------------------------ reorder ---------------------------------------------------------

    private suspend fun AppEnv.order() =
        planner.projects
            .observeAll()
            .first()
            .map { it.id }

    @Test
    fun thousandsOfRandomMovesAlwaysGiveTheAskedOrderAndTouchOnlySortKeys() =
        runBlocking {
            val t = TestPlanner("a")
            val env = AppEnv(t.planner)
            repeat(7) { Commands.createProject(env, "P$it") }
            var model = env.order()
            val random = Random(18)
            repeat(1_500) { step ->
                val from = random.nextInt(model.size)
                // mostly squeeze into the same two places, so the keys run out of room
                val to = if (random.nextBoolean()) 1 else random.nextInt(model.size)
                val moving = model[from]
                val expected = model.toMutableList().also { it.remove(moving) }.also { it.add(to, moving) }
                val rows = t.rows("project")
                Commands.moveProject(env, moving, to)
                model = env.order()
                assertEquals(expected, model, "step $step")
                // columns are id, name, color, archived, sort_key, deleted in table order
                assertEquals(rows.size, t.rows("project").size)
            }
            assertTrue(
                env.planner.changes
                    .all()
                    .drop(7 * 5)
                    .all { it.key.entity == "project" && it.key.field == "sortKey" },
                "moves write sort keys and nothing else",
            )
            val longest =
                env.planner.projects
                    .observeAll()
                    .first()
                    .maxOf { it.sortKey.length }
            assertTrue(longest < 500, "sort keys stay small enough: $longest")
        }

    @Test
    fun projectsWithEmptyEqualOrForeignSortKeysCanStillBeReordered() =
        runBlocking {
            for (keys in listOf(
                listOf("", "", ""),
                listOf("a", "a0", "a00"),
                listOf("0", "00", "000"),
                listOf("ü", "-", "a b"),
                listOf("z", "z", "z"),
            )) {
                val env = AppEnv(TestPlanner("a").planner)
                keys.forEachIndexed { i, key -> env.planner.projects.create(Project("p$i", "P$i", sortKey = key)) }
                for (moving in listOf("p0", "p1", "p2")) {
                    for (to in 0..2) {
                        val expected =
                            env
                                .order()
                                .toMutableList()
                                .also { it.remove(moving) }
                                .also { it.add(to, moving) }
                        Commands.moveProject(env, moving, to)
                        assertEquals(expected, env.order(), "keys $keys: $moving to $to")
                    }
                }
            }
            // out-of-range targets and unknown projects are harmless
            val env = AppEnv(TestPlanner("a").planner)
            repeat(3) { Commands.createProject(env, "P$it") }
            val order = env.order()
            Commands.moveProject(env, "nope", 0)
            assertEquals(order, env.order())
            Commands.moveProject(env, order[0], 99)
            assertEquals(listOf(order[1], order[2], order[0]), env.order())
            Commands.moveProject(env, order[0], -5)
            assertEquals(order, env.order())
        }

    // ------------------------------------------------ rename and recolour ---------------------------------------------

    @Test
    fun blankNamesAreRefusedAndLongUnicodeAndEmojiNamesRoundTrip() =
        runBlocking {
            val a = TestPlanner("a")
            val env = AppEnv(a.planner)
            env.planner.projects.create(Project("p", "Old", color = 123, sortKey = "a"))
            val before = a.snapshot()
            for (blank in listOf("", " ", "   \t\n", "\u00A0", "\u3000")) {
                assertFailsWith<IllegalArgumentException>(blank) { Commands.editProject(env, "p", blank, 0) }
            }
            assertEquals(before, a.snapshot(), "a refused rename writes nothing, not even the colour")
            assertNull(Commands.editProject(env, "no-such", "Name", 0))

            val names = listOf("x".repeat(20_000), "Étude 漢字 العربية", "👩‍👩‍👧‍👦 🎯 e\u0301", "a|b;c'd\"e%_\\")
            for (name in names) {
                Commands.editProject(env, "p", name, 0xFFAD1457)
                assertEquals(
                    name,
                    env.planner.projects
                        .get("p")
                        ?.name,
                )
                val b = TestPlanner("b")
                b.planner.writer.applyRemote(env.planner.changes.all())
                assertEquals(
                    name,
                    b.planner.projects
                        .get("p")
                        ?.name,
                )
                assertEquals(
                    0xFFAD1457,
                    b.planner.projects
                        .get("p")
                        ?.color,
                )
            }
            // saving without a change writes nothing
            val settled = a.snapshot()
            Commands.editProject(env, "p", " " + names.last() + " ", 0xFFAD1457)
            assertEquals(settled.minus("meta"), a.snapshot().minus("meta"))
        }

    // ------------------------------------------------ device preferences ----------------------------------------------

    @Test
    fun aMissingCorruptOrUnwritablePreferenceFileOnlyLosesTheChoice() {
        val folder = Files.createTempDirectory("prefs018")
        val file = folder.resolve("nested").resolve(FileDevicePrefs.FILE_NAME)
        assertEquals(emptySet(), FileDevicePrefs(file).hiddenProjects, "missing")

        val many = (1..2_000).map { "project-$it" }.toSet()
        FileDevicePrefs(file).hiddenProjects = many
        assertEquals(many, FileDevicePrefs(file).hiddenProjects)

        // not UTF-8
        Files.write(file, byteArrayOf(-1, -2, 0, 13, 10, -61))
        assertEquals(emptySet(), FileDevicePrefs(file).hiddenProjects, "undecodable")
        // decodable rubbish is just ids nobody has
        Files.write(file, "\n\n  \nrubbish\n".toByteArray())
        assertEquals(setOf("rubbish"), FileDevicePrefs(file).hiddenProjects)

        // a folder where the file should be: nothing is read or written, and nothing throws
        val blocked = folder.resolve("blocked")
        Files.createDirectories(blocked.resolve("child"))
        val prefs = FileDevicePrefs(blocked)
        assertEquals(emptySet(), prefs.hiddenProjects)
        prefs.hiddenProjects = setOf("p")
        assertEquals(setOf("p"), prefs.hiddenProjects, "kept in memory for this run")

        // the parent is a file
        val plain = folder.resolve("plain").also { Files.write(it, byteArrayOf(1)) }
        val under = FileDevicePrefs(plain.resolve("x.txt"))
        under.hiddenProjects = setOf("p")
        assertEquals(setOf("p"), under.hiddenProjects)

        FileDevicePrefs(file).hiddenProjects = emptySet()
        assertEquals(emptySet(), FileDevicePrefs(file).hiddenProjects)
    }
}
