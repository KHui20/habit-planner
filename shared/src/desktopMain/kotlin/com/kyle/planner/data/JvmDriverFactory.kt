package com.kyle.planner.data

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import java.nio.file.Files
import java.nio.file.Path

/**
 * SQLite database in a file for the desktop app. A new file gets the current schema; an older one is copied to
 * `<name>.bak-v<old>` first and migrated step by step in one transaction together with the version update, and
 * restored from that copy if the migration throws or the process died during it (D24, see [MigrationGuard]). The
 * schema version lives in `PRAGMA user_version`.
 */
class JvmDriverFactory internal constructor(
    private val file: Path,
    private val migrate: (SqlDriver, Long, Long) -> Unit,
) : DriverFactory {
    constructor(file: Path) : this(file, { driver, from, to -> PlannerDatabase.Schema.migrate(driver, from, to) })

    override fun create(): SqlDriver {
        file.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        val url = "jdbc:sqlite:${file.toAbsolutePath()}"
        val target = PlannerDatabase.Schema.version
        val guard = MigrationGuard(fileBackedDatabase(file.toAbsolutePath().toString()))
        // recover() runs before the version is read: the read opens (and would create) the file
        return guard.create(target, { JdbcSqliteDriver(url).use { userVersion(it) } }) { found -> openAndMigrate(url, found, target) }
    }

    /** Create or migrate and set `user_version` in ONE transaction: a killed process leaves the old database intact. */
    @Suppress("TooGenericExceptionCaught") // close the half-open driver on any failure, then rethrow it unchanged
    private fun openAndMigrate(
        url: String,
        found: Long,
        target: Long,
    ): SqlDriver {
        val driver = JdbcSqliteDriver(url)
        try {
            if (found < target) {
                object : TransacterImpl(driver) {}.transaction {
                    if (found == 0L) PlannerDatabase.Schema.create(driver) else migrate(driver, found, target)
                    driver.execute(null, "PRAGMA user_version = $target", 0)
                }
            }
            return driver
        } catch (failure: Exception) {
            driver.close()
            throw failure
        }
    }

    private fun userVersion(driver: SqlDriver): Long =
        driver
            .executeQuery(null, "PRAGMA user_version", { cursor ->
                QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L)
            }, 0)
            .value

    private fun JdbcSqliteDriver.use(block: (JdbcSqliteDriver) -> Long): Long =
        try {
            block(this)
        } finally {
            close()
        }
}
