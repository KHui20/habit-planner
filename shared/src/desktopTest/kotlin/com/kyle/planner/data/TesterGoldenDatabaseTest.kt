@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod", "TooGenericExceptionThrown")

package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.db.V1Schema
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.Streak
import com.kyle.planner.planning.StreakUnit
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.sql.DriverManager
import java.sql.Statement
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val REGENERATE = "PLANNER_REGENERATE_GOLDEN"
private const val DB = "planner.db"

/** 2026-12-24T10:00Z, a Thursday. */
private const val NOW = 1_798_106_400_000L
private const val HOUR = 3_600_000L

private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private typealias Tables = Map<String, List<Map<String, String?>>>

/**
 * Tester (T-020, D24): golden databases. `shared/src/commonTest/resources/golden/v<N>/planner.db` is a populated
 * database of schema version N; `golden/README.md` says how it is made. Every test works on a copy in a temp folder
 * and opens it through [JvmDriverFactory] (and so through [MigrationGuard]), as the app does.
 *
 * A new migration needs nothing new here: the loop below picks up `golden/v<current>` once it has been generated,
 * and then checks that every older fixture migrates with every old row unchanged and a backup made.
 */
class TesterGoldenDatabaseTest {
    private val current = PlannerDatabase.Schema.version

    /** A further fixture of an old version: v3 with something in every column v3 added (T-036). */
    private val extras = mapOf("v3-data" to 3L)

    private val fixtures get() = (1..current).associateBy { "v$it" } + extras

    private fun fixtureBytes(name: String): ByteArray =
        assertNotNull(
            javaClass.classLoader.getResource("golden/$name/$DB"),
            "no golden database $name; see golden/README.md",
        ).readBytes()

    private fun copyOfFixture(name: String): Path =
        Files
            .createTempDirectory("golden-$name")
            .also { it.toFile().deleteOnExit() }
            .resolve(DB)
            .also { Files.write(it, fixtureBytes(name)) }

    private fun tables(file: Path): Tables =
        JdbcSqliteDriver("jdbc:sqlite:$file").let { driver ->
            try {
                driver.tableNames().associateWith { table -> driver.rows(table) }
            } finally {
                driver.close()
            }
        }

    private fun SqlDriver.strings(
        sql: String,
        columns: Int,
    ): List<List<String?>> =
        executeQuery(null, sql, { cursor ->
            val rows = mutableListOf<List<String?>>()
            while (cursor.next().value) rows += List(columns) { cursor.getString(it) }
            QueryResult.Value(rows)
        }, 0).value

    private fun SqlDriver.tableNames() = strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", 1).map { it[0]!! }

    private fun SqlDriver.rows(table: String): List<Map<String, String?>> {
        val columns = strings("SELECT name FROM pragma_table_info('$table') ORDER BY cid", 1).map { it[0]!! }
        return strings("SELECT ${columns.joinToString()} FROM $table ORDER BY rowid", columns.size).map { columns.zip(it).toMap() }
    }

    private fun userVersion(file: Path) =
        JdbcSqliteDriver("jdbc:sqlite:$file").let { driver ->
            try {
                driver.strings("PRAGMA user_version", 1)[0][0]!!.toLong()
            } finally {
                driver.close()
            }
        }

    private fun files(file: Path) = Files.list(file.parent).use { names -> names.map { it.fileName.toString() }.sorted().toList() }

    @Test
    fun everyGoldenDatabaseOpensThroughTheRealFactoryWithEveryOldRowUnchangedAndABackupWhenMigrated() {
        for ((name, version) in fixtures) {
            val file = copyOfFixture(name)
            assertEquals(version, userVersion(file), "golden/$name has the wrong user_version")
            val before = tables(file)
            assertEquals(11, before.size, "v$version: $before")
            for (table in before.keys - "peer_cursor") assertTrue(before.getValue(table).isNotEmpty(), "v$version: $table is empty")

            JvmDriverFactory(file).create().close()

            assertEquals(current, userVersion(file))
            val after = tables(file)
            for ((table, rows) in before) {
                val kept = after.getValue(table).map { row -> row.filterKeys { it in rows.firstOrNull().orEmpty() } }
                assertEquals(rows, kept, "$name -> v$current changed $table")
                val added = after.getValue(table).map { row -> row.filterKeys { it !in rows.firstOrNull().orEmpty() } }
                // v1 had no occurrence.pushed: 1.sqm gives it its default
                assertTrue(
                    added.all { row -> row.all { (column, value) -> value == null || (column == "pushed" && value == "[]") } },
                    "$name: a new column of $table is not NULL",
                )
            }
            if (version < current) {
                assertEquals(listOf(DB, "$DB.bak-v$version"), files(file), "backup made, marker removed")
                assertContentEquals(fixtureBytes(name), Files.readAllBytes(file.resolveSibling("$DB.bak-v$version")))
            } else {
                assertEquals(listOf(DB), files(file), "an up-to-date database gets no backup")
                assertContentEquals(fixtureBytes(name), Files.readAllBytes(file), "opening must not rewrite it")
            }
        }
    }

    @Test
    fun aFailedUpgradeOfAGoldenDatabaseIsPutBackByteForByte() {
        for ((name, _) in fixtures.filterValues { it < current }) {
            val file = copyOfFixture(name)
            val failing =
                JvmDriverFactory(file) { driver, from, to ->
                    PlannerDatabase.Schema.migrate(driver, from, to)
                    driver.execute(null, "DELETE FROM item", 0)
                    error("boom")
                }
            val failure = assertFailsWith<MigrationFailedException> { failing.create() }
            assertEquals(MigrationOutcome.RESTORED, failure.outcome)
            assertContentEquals(fixtureBytes(name), Files.readAllBytes(file))
            assertFalse(Files.exists(file.resolveSibling("$DB.migrating")))
        }
    }

    @Test
    fun everyGoldenDatabaseReadsBackThroughTheApp() =
        runBlocking {
            for (version in 1..current) {
                val driver = JvmDriverFactory(copyOfFixture("v$version")).create()
                var ids = 0
                val planner =
                    Planner(
                        driver,
                        TestClock(NOW),
                        { TimeZone.UTC },
                        ids = { "read-${++ids}" },
                        context = EmptyCoroutineContext,
                    )
                val planning = Planning(planner)
                assertEquals("golden-device", planner.writer.deviceId)

                val settings = planner.settings.get()
                assertEquals(LocalTime(2, 0), settings.dayStart)
                assertEquals("Europe/Berlin", settings.timeZoneId)
                assertEquals(TODAY, planner.today())

                val projects =
                    planner.db.projectQueries
                        .selectLive()
                        .executeAsList()
                        .map { it.name }
                assertEquals(listOf("Home", "Work"), projects)
                val items =
                    planner.items
                        .observeAll()
                        .first()
                        .associateBy { it.id }
                assertEquals("move" to "boxes", items.getValue("boxes").parentId to items.getValue("tape").parentId)
                assertNull(items["binned"], "tombstoned items stay gone")

                val today = planning.days.day(TODAY)
                val byId = today.timed.associateBy { it.item.id }
                assertEquals(LocalTime(2, 0), byId.getValue("next").start)
                assertEquals(1, byId.getValue("next").startDayOffset, "+1 day line")
                assertEquals(OccurrenceStatus.OPEN, byId.getValue("snooze").status)
                assertNotNull(
                    today.lines
                        .single { it.item.id == "read" }
                        .timer.runningEntryId,
                    "the running timer",
                )
                assertEquals(listOf("missed"), today.missed.map { it.item.id })

                val moved = assertNotNull(planner.occurrences.get("snooze", day(-1)))
                assertEquals(OccurrenceStatus.MOVED to TODAY, moved.status to moved.movedTo)
                assertEquals(if (version >= 2) listOf("lunch") else emptyList(), moved.pushed.map { it.itemId })
                assertFalse(planning.days.day(day(2)).cascadeTimes)

                val streaks = planning.stats.streaks()
                assertEquals(Streak(6, StreakUnit.DAYS), streaks.getValue("stretch"))
                assertEquals(StreakUnit.WEEKS, streaks.getValue("gym").unit)
                assertEquals(1, streaks.getValue("gym").count)
                val week = planning.stats.week(TODAY)
                assertEquals(25L, week.minutesByItem.getValue("stretch"), "a finished timer and a manual log")

                assertEquals(
                    1,
                    planner.db.changeLogQueries
                        .selectQuarantined()
                        .executeAsList()
                        .size,
                )
                // the database is still writable after all that
                planning.days.setStatus("stretch", TODAY, OccurrenceStatus.DONE)
                assertEquals(Streak(7, StreakUnit.DAYS), planning.stats.streaks().getValue("stretch"))
                driver.close()
            }
        }

    // ---------------- making the fixtures ----------------

    /** Writes a fresh schema-v[current] database with fixed ids and clock, through the app's own services. */
    private fun generate(file: Path) {
        val driver = JvmDriverFactory(file).create()
        val clock = TestClock(NOW)
        var next = 0
        val planner =
            Planner(
                driver,
                clock,
                { TimeZone.UTC },
                ids = { "g-${(++next).toString().padStart(4, '0')}" },
                deviceIds = { "golden-device" },
                context = EmptyCoroutineContext,
            )
        runBlocking { populate(planner, clock) }
        driver.execute(null, "INSERT INTO peer_cursor(device_id, seq) VALUES ('phone-2', 42)", 0)
        driver.execute(null, "VACUUM", 0)
        driver.close()
    }

    private suspend fun populate(
        planner: Planner,
        clock: TestClock,
    ) {
        val planning = Planning(planner)

        fun at(
            offsetDays: Int,
            hour: Int,
        ) {
            clock.nowMs = NOW + offsetDays * 24 * HOUR + (hour - 10) * HOUR
        }
        at(-7, 9)
        planner.settings.update { it.copy(dayStart = LocalTime(2, 0), timeZoneId = "Europe/Berlin") }
        planner.projects.create(Project("home", "Home", color = 0xFF2E7D32, sortKey = "a"))
        planner.projects.create(Project("work", "Work", color = 0xFF1565C0, sortKey = "b"))

        suspend fun item(
            id: String,
            title: String,
            kind: ItemKind = ItemKind.TASK,
            project: String? = null,
            parent: String? = null,
        ) = planner.items.create(Item(id, kind, title, projectId = project, parentId = parent, sortKey = id))

        item("move", "Move flat", project = "home")
        item("boxes", "Pack boxes", parent = "move")
        item("tape", "Buy tape", parent = "boxes")
        item("report", "Quarterly report", project = "work")
        planner.items.update("report") {
            it.copy(
                priority = 3,
                dueDate = day(5),
                notes = "Draft \"v2\"\nÄ ü 漢字 🎯",
                defaultStartTime = LocalTime(13, 0),
                defaultMinutes = 45,
            )
        }
        listOf("late", "next", "lunch", "snooze", "missed", "binned", "loose").forEach { item(it, "Task $it") }

        fun habit(id: String) = id to ItemKind.HABIT
        for ((id, kind) in listOf("stretch", "run", "water", "gym", "read").map(::habit)) item(id, "Habit $id", kind)
        planner.items.update("read") { it.copy(targetMinutes = 20) }
        val start = day(-6)
        planner.schedules.create(Schedule("s-stretch", "stretch", Recurrence.Daily, start))
        planner.schedules.create(Schedule("s-run", "run", Recurrence.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)), start))
        planner.schedules.create(Schedule("s-water", "water", Recurrence.EveryNDays(2, start), start, endDate = day(30)))
        planner.schedules.create(Schedule("s-gym", "gym", Recurrence.TimesPerWeek(3), day(-10)))
        planner.schedules.create(Schedule("s-read", "read", Recurrence.Daily, start))

        for (offset in -6..-1) {
            at(offset, 8)
            planning.days.setStatus("stretch", day(offset), OccurrenceStatus.DONE)
        }
        // last week (Mon 14 - Sun 20) meets the quota of three, this week has one so far
        for (offset in listOf(-9, -8, -7, -2)) {
            planning.days.setStatus("gym", day(offset), OccurrenceStatus.DONE)
        }
        planning.days.setStatus("water", day(-4), OccurrenceStatus.SKIPPED)

        at(-3, 9)
        planning.backlog.addToDay("missed", day(-3))
        planning.backlog.addToDay("tape", day(-3))
        planning.days.setStatus("tape", day(-3), OccurrenceStatus.DONE)

        at(-2, 9)
        val entry = planning.days.startTimer("stretch", day(-2))
        clock.nowMs += 15 * 60_000
        planning.days.stopTimer(entry.id)
        planning.timeLog.logTime("stretch", day(-2), 10)

        at(-1, 9)
        planning.backlog.addToDay("lunch", TODAY, LocalTime(12, 0), 30)
        planning.backlog.addToDay("snooze", day(-1), LocalTime(11, 45), 30)
        planning.days.moveToDate("snooze", day(-1), TODAY)

        at(0, 9)
        // with a 02:00 day start, 01:00 is the last hour of the day: the next line is pushed to "+1 day"
        planning.backlog.addToDay("late", TODAY, LocalTime(1, 0), 60)
        planning.backlog.addToDay("next", TODAY, LocalTime(1, 30), 15)
        planning.backlog.addToDay("loose", TODAY)
        planning.backlog.removeFromDay("loose", TODAY)
        planning.timeline.setCascade(day(2), false)
        planner.items.delete("binned")
        planning.days.startTimer("read", TODAY)
        planner.timeEntries.create(
            com.kyle.planner.domain.TimeEntry(
                "g-deleted-entry",
                OccurrenceId.of("report", TODAY),
                clock.now(),
                clock.now(),
                manual = true,
            ),
        )
        planner.timeEntries.delete("g-deleted-entry")

        // a change from a device whose clock is two days ahead: kept, not applied
        val far = Hlc(clock.nowMs + 48 * HOUR, 0, "phone-2")
        planner.writer.applyRemote(listOf(Change("remote-1", "phone-2", far, FieldKey("project", "home", "name"), JsonPrimitive("Haus"))))
    }

    /** Schema v1 (no `occurrence.pushed`) holding the same rows. */
    private fun deriveV1(
        v2: Path,
        v1: Path,
    ) {
        JdbcSqliteDriver("jdbc:sqlite:$v1").apply {
            V1Schema.create(this)
            close()
        }
        DriverManager.getConnection("jdbc:sqlite:$v1").use { connection ->
            connection.createStatement().use { copyRows(it, v2) }
        }
    }

    private fun copyRows(
        statement: Statement,
        v2: Path,
    ) {
        statement.execute("ATTACH DATABASE '$v2' AS new")
        val tables = statement.strings("SELECT name FROM main.sqlite_master WHERE type = 'table' ORDER BY name")
        for (table in tables) {
            val list = statement.strings("SELECT name FROM pragma_table_info('$table', 'main')").joinToString()
            // v1 had no "pushed" field, so no change rows or clocks for it either
            val skip = if (table == "change_log" || table == "field_clock") " WHERE field <> 'pushed'" else ""
            statement.execute("INSERT INTO main.$table($list) SELECT $list FROM new.$table$skip ORDER BY rowid")
        }
        statement.execute("DETACH DATABASE new")
        statement.execute("VACUUM")
    }

    private fun Statement.strings(sql: String): List<String> =
        executeQuery(sql).use { rows ->
            buildList { while (rows.next()) add(rows.getString(1)) }
        }

    @Test
    fun theGeneratorIsDeterministicAndStillMatchesTheCheckedInFixture() {
        val folder = Files.createTempDirectory("golden-gen")
        val first = folder.resolve("first.db")
        val second = folder.resolve("second.db")
        generate(first)
        generate(second)
        assertContentEquals(Files.readAllBytes(first), Files.readAllBytes(second), "two generations differ")

        if (System.getenv(REGENERATE) != null) {
            // the working directory of the test is the shared module
            val golden = Paths.get("src/commonTest/resources/golden")
            val target = golden.resolve("v$current")
            Files.createDirectories(target)
            Files.write(target.resolve(DB), Files.readAllBytes(first))
            if (current == 2L) {
                val v1 = folder.resolve("v1.db")
                deriveV1(first, v1)
                Files.createDirectories(golden.resolve("v1"))
                Files.write(golden.resolve("v1").resolve(DB), Files.readAllBytes(v1))
            }
            return
        }
        // rows, not bytes: a newer SQLite library stamps its own version number into the file header
        assertEquals(tables(copyOfFixture("v$current")), tables(first), "regenerate golden/v$current (golden/README.md)")
    }
}
