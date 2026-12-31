package com.kyle.planner.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals

/** v1 -> current keeps every existing row and gives old occurrences an empty `pushed` list. */
class MigrationTest {
    @Test
    fun migrationFromOneKeepsRowsAndEndsAtTheSchemaOfANewDatabase() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        V1Schema.create(driver)
        driver.execute(null, "INSERT INTO item(id, kind, title) VALUES ('a', 'TASK', 'Write report')", 0)
        driver.execute(
            null,
            "INSERT INTO occurrence(id, item_id, date, status, planned_start, planned_minutes, sort_key) " +
                "VALUES ('a:2026-12-01', 'a', '2026-12-01', 'DONE', '09:00', 30, 'm')",
            0,
        )

        PlannerDatabase.Schema.migrate(driver, 1, PlannerDatabase.Schema.version)

        val db = PlannerDatabase(driver)
        val occurrence = db.occurrenceQueries.selectById("a:2026-12-01").executeAsOne()
        assertEquals(
            Occurrence(
                "a:2026-12-01",
                "a",
                "2026-12-01",
                "DONE",
                null,
                "09:00",
                30,
                0,
                "m",
                null,
                "[]",
                false,
                title = null,
                notes = null,
                reminder_minutes_before = null,
                target_minutes = null,
            ),
            occurrence,
        )
        assertEquals(
            "Write report",
            db.itemQueries
                .selectById("a")
                .executeAsOne()
                .title,
        )
        assertEquals(columns(fresh()), columns(driver))
    }

    private fun fresh() = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { PlannerDatabase.Schema.create(it) }

    /** (table, column, type, notnull, default, pk) for every table; column order is ignored (ALTER appends). */
    private fun columns(driver: JdbcSqliteDriver): Set<List<String?>> =
        PlannerDatabase
            .allTableNames()
            .flatMap { table ->
                driver
                    .executeQuery(null, "PRAGMA table_info($table)", { cursor ->
                        val rows = mutableListOf<List<String?>>()
                        while (cursor.next().value) {
                            rows +=
                                listOf(
                                    table,
                                    cursor.getString(1),
                                    cursor.getString(2),
                                    cursor.getString(3),
                                    cursor.getString(4),
                                    cursor.getString(5),
                                )
                        }
                        app.cash.sqldelight.db.QueryResult
                            .Value(rows)
                    }, 0)
                    .value
            }.toSet()
}
