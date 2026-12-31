package com.kyle.planner.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The schema of 0.1.x (docs/spec/schema-v2-from-apk.sql, extracted from the APK) stays the base of every later one:
 * a new database is that schema plus the columns of v3 and v4, and each migration only adds columns.
 */
class SchemaFromApkTest {
    /** What v3 and v4 append to the v2 CREATE statements, per table (item has a notes column of its own since v1). */
    private val newColumns =
        mapOf(
            "project" to ", external_id TEXT, notes TEXT",
            "item" to ", external_id TEXT, done_override INTEGER, reminder_minutes_before INTEGER",
            "schedule" to
                ", title TEXT, notes TEXT, default_start_time TEXT, default_minutes INTEGER, " +
                "reminder_minutes_before INTEGER, target_minutes INTEGER",
            "occurrence" to ", title TEXT, notes TEXT, reminder_minutes_before INTEGER, target_minutes INTEGER",
        )

    private fun withoutNewColumns(statement: String): String {
        val added = newColumns.entries.firstOrNull { statement.startsWith("CREATE TABLE ${it.key} ") } ?: return statement
        return statement.replace(added.value, "")
    }

    @Test
    fun schemaVersionIsFour() {
        assertEquals(4L, PlannerDatabase.Schema.version)
    }

    @Test
    fun generatedStatementsAreTheApkSchemaPlusTheNewColumns() {
        val create = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        PlannerDatabase.Schema.create(create)

        val migrate = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        V1Schema.create(migrate)
        migrate.statements.clear()
        PlannerDatabase.Schema.migrate(migrate, 1, 2)

        val v2 = create.statements.map { withoutNewColumns(SpecFiles.normalise(it)) }
        val generated = (v2 + migrate.statements.map(SpecFiles::normalise)).sorted()
        val spec = SpecFiles.schemaStatements().sorted()
        assertEquals(20, spec.size, "11 tables, 8 indexes and 1 migration statement")
        assertEquals(spec.joinToString("\n"), generated.joinToString("\n"))
    }

    @Test
    fun oneToTwoIsOnlyThePushedColumn() {
        assertEquals(
            listOf("ALTER TABLE occurrence ADD COLUMN pushed TEXT NOT NULL DEFAULT '[]'"),
            statementsOfMigration(1, 2),
        )
    }

    @Test
    fun twoToThreeOnlyAddsNullableColumns() {
        assertEquals(
            listOf(
                "ALTER TABLE project ADD COLUMN external_id TEXT",
                "ALTER TABLE project ADD COLUMN notes TEXT",
                "ALTER TABLE item ADD COLUMN external_id TEXT",
                "ALTER TABLE item ADD COLUMN done_override INTEGER",
                "ALTER TABLE item ADD COLUMN reminder_minutes_before INTEGER",
            ),
            statementsOfMigration(2, 3),
        )
    }

    @Test
    fun threeToFourOnlyAddsNullableColumns() {
        val added =
            listOf("title TEXT", "notes TEXT", "default_start_time TEXT", "default_minutes INTEGER")
                .map { "ALTER TABLE schedule ADD COLUMN $it" } +
                listOf("reminder_minutes_before INTEGER", "target_minutes INTEGER")
                    .map { "ALTER TABLE schedule ADD COLUMN $it" } +
                listOf("title TEXT", "notes TEXT", "reminder_minutes_before INTEGER", "target_minutes INTEGER")
                    .map { "ALTER TABLE occurrence ADD COLUMN $it" }
        assertEquals(added, statementsOfMigration(3, 4))
    }

    private fun statementsOfMigration(
        from: Long,
        to: Long,
    ): List<String> {
        val driver = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        V1Schema.create(driver)
        PlannerDatabase.Schema.migrate(driver, 1, from)
        driver.statements.clear()
        PlannerDatabase.Schema.migrate(driver, from, to)
        return driver.statements.map(SpecFiles::normalise)
    }
}
