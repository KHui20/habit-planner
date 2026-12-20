package com.kyle.planner.db

import app.cash.sqldelight.db.SqlDriver

/**
 * Schema v1 (before 0.1.0 added `occurrence.pushed`): the v2 CREATE statements from the APK spec with the
 * `pushed` column (and its comment) removed and without the ALTER statement.
 */
object V1Schema {
    fun statements(): List<String> =
        SpecFiles
            .rawSchemaStatements()
            .filterNot { it.startsWith("ALTER") }
            .sortedBy { !it.startsWith("CREATE TABLE") } // tables before their indexes
            .map { statement ->
                statement
                    .lines()
                    .filterNot {
                        it.trimStart().startsWith("-- JSON list") ||
                            it.trimStart().startsWith("pushed ")
                    }.joinToString("\n")
            }

    fun create(driver: SqlDriver) {
        statements().forEach { driver.execute(null, it, 0) }
        driver.execute(null, "PRAGMA user_version = 1", 0)
    }
}
