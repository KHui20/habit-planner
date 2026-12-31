package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.planning.Planning
import com.kyle.planner.planning.SeriesScope
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

private typealias Table = List<Map<String, String?>>

/**
 * T-036, D24: schema v4 only adds columns. `golden/v3-data` was written by the v3 code with something in every table
 * and in every column v3 added (reminders, import keys, notes, done overrides, deleted days).
 */
class GoldenV4MigrationTest {
    private val added =
        mapOf(
            "schedule" to
                setOf("title", "notes", "default_start_time", "default_minutes", "reminder_minutes_before", "target_minutes"),
            "occurrence" to setOf("title", "notes", "reminder_minutes_before", "target_minutes"),
        )

    private fun fixture(name: String): ByteArray = assertNotNull(javaClass.classLoader.getResource("golden/$name/planner.db")).readBytes()

    private fun inCopyOf(
        name: String,
        block: (Path) -> Unit,
    ) {
        val dir = Files.createTempDirectory("golden-v4-")
        try {
            block(dir.resolve("planner.db").also { Files.write(it, fixture(name)) })
        } finally {
            dir.toFile().deleteRecursively()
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

    private fun <T> open(
        file: Path,
        block: (SqlDriver) -> T,
    ): T {
        val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
        try {
            return block(driver)
        } finally {
            driver.close()
        }
    }

    private fun tables(file: Path): Map<String, Table> =
        open(file) { driver ->
            driver
                .strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", 1)
                .map { it[0]!! }
                .associateWith { table ->
                    val columns = driver.strings("SELECT name FROM pragma_table_info('$table') ORDER BY cid", 1).map { it[0]!! }
                    driver.strings("SELECT ${columns.joinToString()} FROM $table ORDER BY rowid", columns.size).map {
                        columns.zip(it).toMap()
                    }
                }
        }

    private fun version(file: Path) = open(file) { it.strings("PRAGMA user_version", 1)[0][0] }

    private fun upgrade(name: String) =
        inCopyOf(name) { file ->
            val before = tables(file)

            JvmDriverFactory(file).create().close()

            assertEquals("4", version(file))
            val after = tables(file)
            assertEquals(before.keys, after.keys)
            for ((table, rows) in before) {
                val new = added[table].orEmpty()
                val now = after.getValue(table)
                assertEquals(rows, now.map { it - new }, "$table: an old row or value changed")
                now.forEach { row -> new.forEach { assertEquals(true, it in row && row[it] == null, "$table.$it must be NULL") } }
            }
            assertContentEquals(fixture(name), Files.readAllBytes(file.resolveSibling("planner.db.bak-v3")))
        }

    @Test
    fun theFullV3DatabaseMigratesWithEveryRowUnchangedAndABackup() {
        open(Files.createTempFile("v3-data", ".db").also { Files.write(it, fixture("v3-data")) }) { driver ->
            assertEquals("3", driver.strings("PRAGMA user_version", 1)[0][0])
            val filled =
                "SELECT (SELECT count(*) FROM item WHERE reminder_minutes_before IS NOT NULL), " +
                    "(SELECT count(*) FROM item WHERE external_id IS NOT NULL), " +
                    "(SELECT count(*) FROM item WHERE done_override IS NOT NULL), " +
                    "(SELECT count(*) FROM project WHERE notes IS NOT NULL), " +
                    "(SELECT count(*) FROM occurrence WHERE moved_to = date)"
            driver.strings(filled, 5)[0].forEach { assertEquals(false, it == "0", "the fixture has an empty v3 column") }
        }
        upgrade("v3-data")
    }

    @Test
    fun theGoldenV3DatabaseMigratesWithEveryRowUnchangedAndABackup() = upgrade("v3")

    @Test
    fun aFailureAfterAllNewColumnsPutsTheV3FileBackByteForByte() =
        inCopyOf("v3-data") { file ->
            val failing =
                JvmDriverFactory(file) { driver, from, to ->
                    PlannerDatabase.Schema.migrate(driver, from, to)
                    error("injected")
                }
            val failure = assertFailsWith<MigrationFailedException> { failing.create() }
            assertEquals(MigrationOutcome.RESTORED, failure.outcome)
            assertContentEquals(fixture("v3-data"), Files.readAllBytes(file))

            JvmDriverFactory(file).create().close()
            assertEquals("4", version(file))
        }

    @Test
    fun theGoldenV4DatabaseOpensWithoutAWrite() =
        inCopyOf("v4") { file ->
            JvmDriverFactory(file).create().close()
            assertContentEquals(fixture("v4"), Files.readAllBytes(file))
            val left =
                file.parent
                    .toFile()
                    .list()!!
                    .toList()
            assertEquals(listOf("planner.db"), left)
        }

    @Test
    fun theMigratedDataReadsAsBeforeAndTakesAScopedChange() =
        inCopyOf("v3-data") { file ->
            val driver = JvmDriverFactory(file).create()
            val clock = TestClock(TestPlanner.START_MS + 3_600_000)
            var next = 0
            val planner =
                Planner(driver, clock, { TimeZone.UTC }, { "new-${++next}" }, { "golden-device" }, EmptyCoroutineContext)
            val planning = Planning(planner)

            fun date(day: Int) = LocalDate(2026, 12, day)

            runBlocking {
                suspend fun read(day: Int) =
                    planning.days
                        .day(date(day))
                        .lines
                        .single { it.item.title == "Read" }
                assertEquals(LocalTime(9, 30), read(24).start)
                assertEquals(10, read(24).item.reminderMinutesBefore)
                assertEquals(OccurrenceStatus.DONE, read(22).status)

                val seven = SeriesValues(start = Pinned(LocalTime(7, 0)))
                planning.seriesEdits.change(read(24).item.id, date(24), SeriesScope.THIS_AND_FOLLOWING, seven)

                assertEquals(listOf(9, 9, 9, 7, 7), listOf(21, 22, 23, 24, 26).map { read(it).start!!.hour })
                assertEquals(OccurrenceStatus.DONE, read(22).status)
            }
            driver.close()
        }
}
