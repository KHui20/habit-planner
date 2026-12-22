package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import kotlinx.datetime.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** A settable clock for tests. */
class TestClock(
    var nowMs: Long,
) : Clock {
    override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs)
}

/** An in-memory planner for one device, with readable ids ("<device>-1", "<device>-2", ...). */
class TestPlanner(
    val device: String,
    val clock: TestClock = TestClock(START_MS),
) {
    val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) }
    private var next = 0
    val planner =
        Planner(
            driver = driver,
            clock = clock,
            timeZones = { TimeZone.UTC },
            ids = { "$device-${++next}" },
            deviceIds = { device },
            context = EmptyCoroutineContext,
        )

    /** Every row of [table] as strings, ordered by all columns. */
    fun rows(table: String): List<List<String?>> {
        val columns = columns(table)
        return driver
            .executeQuery(null, "SELECT ${columns.joinToString()} FROM $table ORDER BY ${columns.joinToString()}", { cursor ->
                val rows = mutableListOf<List<String?>>()
                while (cursor.next().value) rows += columns.indices.map { cursor.getString(it) }
                QueryResult.Value(rows)
            }, 0)
            .value
    }

    private fun columns(table: String): List<String> =
        driver
            .executeQuery(null, "PRAGMA table_info($table)", { cursor ->
                val names = mutableListOf<String>()
                while (cursor.next().value) names += cursor.getString(1)!!
                QueryResult.Value(names)
            }, 0)
            .value

    companion object {
        /** 2026-12-24T10:00:00Z */
        const val START_MS = 1_798_106_400_000L
    }
}
