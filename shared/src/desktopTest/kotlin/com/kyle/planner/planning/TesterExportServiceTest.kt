package com.kyle.planner.planning

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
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
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.TimeEntry
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.time.measureTimedValue

private const val MINUTE = 60_000L
private val EVER_FROM = LocalDate(1900, 1, 1)
private val EVER_TO = LocalDate(2100, 12, 31)

/** Notes the thread of every statement. */
private class ThreadDriver(
    private val delegate: SqlDriver,
) : SqlDriver by delegate {
    val threads = mutableListOf<String>()

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        synchronized(threads) { threads += "write: " + Thread.currentThread().name }
        return delegate.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        synchronized(threads) { threads += Thread.currentThread().name }
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}

class TesterExportServiceTest {
    @Test
    fun theExportReadsOnTheDataThreadAndNeverWrites() {
        val pool = Executors.newSingleThreadExecutor { Thread(it, "tester-data") }
        try {
            val driver = ThreadDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) })
            var n = 0
            val clock = TestClock(TestPlanner.START_MS)
            val planner =
                Planner(driver, clock, { TimeZone.UTC }, ids = { "t-${++n}" }, deviceIds = { "t" }, context = pool.asCoroutineDispatcher())
            val planning = Planning(planner)
            runBlocking {
                planner.items.create(Item("a", ItemKind.TASK, "A"))
                val at = Instant.fromEpochMilliseconds(TestPlanner.START_MS)
                planner.timeEntries.create(TimeEntry("e", OccurrenceId.of("a", LocalDate(2026, 12, 24)), at, at))
                driver.threads.clear()
                planning.export.timeLog(EVER_FROM, EVER_TO)
            }

            assertTrue(driver.threads.isNotEmpty())
            // coroutine debugging may append " @coroutine#n" to the thread's name
            assertTrue(driver.threads.all { it.startsWith("tester-data") }, "${driver.threads}")
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun theDatabaseFileIsByteForByteTheSameAfterAnExportEvenWithAPurgeDue() =
        runTest {
            val directory = Files.createTempDirectory("tester-export").toFile()
            val driver = JvmDriverFactory(File(directory, "planner.db").toPath()).create()
            try {
                val clock = TestClock(TestPlanner.START_MS)
                val planner = Planner(driver, clock, { TimeZone.UTC })
                val planning = Planning(planner)
                planner.items.create(Item("old", ItemKind.TASK, "Deleted long ago"))
                planner.items.create(Item("run", ItemKind.TASK, "Running"))
                val day = LocalDate(2026, 12, 24)
                val at = Instant.fromEpochMilliseconds(TestPlanner.START_MS)
                planner.timeEntries.create(TimeEntry("e1", OccurrenceId.of("old", day), at, at))
                planner.items.delete("old")
                clock.nowMs += 45L * 86_400_000L
                planner.timeEntries.create(TimeEntry("e2", OccurrenceId.of("run", day), at))

                fun snapshot() = directory.listFiles()!!.sortedBy { it.name }.map { it.name to it.readBytes().toList() }
                val before = snapshot()

                val file = planning.export.timeLog(EVER_FROM, EVER_TO)
                planning.export.timeLog(day, day)

                assertEquals(2, file.rows)
                assertEquals(before, snapshot())
            } finally {
                driver.close()
                directory.deleteRecursively()
            }
        }

    @Test
    fun aHundredThousandEntriesAllArriveAndTheSecondBuildIsTheSameBytes() =
        runTest {
            val t = TestPlanner("d")
            val planning = Planning(t.planner)
            repeat(200) { n ->
                val parent = if (n % 20 == 0) null else "i${n - 1}"
                t.planner.items.create(Item("i$n", ItemKind.TASK, "Item, \"$n\"", parentId = parent))
            }
            val entries = 100_000
            t.driver.execute(null, "BEGIN", 0)
            repeat(entries) { n ->
                val start = TestPlanner.START_MS - n * 5 * MINUTE
                val day = LocalDate.fromEpochDays((start / 86_400_000L).toInt())
                t.driver.execute(
                    null,
                    "INSERT INTO time_entry VALUES ('m$n', 'i${n % 200}:$day', $start, ${start + 90_500}, 0, 0)",
                    0,
                )
            }
            t.driver.execute(null, "COMMIT", 0)

            val (file, took) = measureTimedValue { planning.export.timeLog(EVER_FROM, EVER_TO) }
            println("TESTER: $entries entries, ${file.bytes.size} bytes, built in $took")

            assertEquals(entries, file.rows)
            val records = testerRecords(file.bytes)
            assertEquals(entries, records.size)
            assertEquals(planning.stats.summary(EVER_FROM, EVER_TO).minutes, records.sumOf { it[7].toLong() })
            assertContentEquals(file.bytes, planning.export.timeLog(EVER_FROM, EVER_TO).bytes)
        }
}
