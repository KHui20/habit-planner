package com.kyle.planner.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-019: SQLDelight must generate exactly the schema of 0.1.0 (docs/spec/schema-v2-from-apk.sql):
 * the CREATE statements of a new database plus the v1 -> v2 migration, compared with whitespace normalised.
 */
class SchemaFromApkTest {
    @Test
    fun schemaVersionIsTwo() {
        assertEquals(2L, PlannerDatabase.Schema.version)
    }

    @Test
    fun generatedStatementsEqualTheApkSchema() {
        val create = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        PlannerDatabase.Schema.create(create)

        val migrate = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        V1Schema.create(migrate)
        migrate.statements.clear()
        PlannerDatabase.Schema.migrate(migrate, 1, 2)

        val generated = (create.statements + migrate.statements).map(SpecFiles::normalise).sorted()
        val spec = SpecFiles.schemaStatements().sorted()
        assertEquals(20, spec.size, "11 tables, 8 indexes and 1 migration statement")
        assertEquals(spec.joinToString("\n"), generated.joinToString("\n"))
    }

    @Test
    fun migrationIsOnlyThePushedColumn() {
        val driver = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        V1Schema.create(driver)
        driver.statements.clear()
        PlannerDatabase.Schema.migrate(driver, 1, 2)
        assertEquals(
            listOf("ALTER TABLE occurrence ADD COLUMN pushed TEXT NOT NULL DEFAULT '[]'"),
            driver.statements.map(SpecFiles::normalise),
        )
    }
}
