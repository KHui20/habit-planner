package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * SQLite database in a file for the desktop app. A new file gets the current schema; an older one is copied to
 * `<name>.bak-v<old>` first (D24) and then migrated step by step. The schema version lives in `PRAGMA user_version`.
 */
class JvmDriverFactory(
    private val file: Path,
) : DriverFactory {
    override fun create(): SqlDriver {
        file.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        val url = "jdbc:sqlite:${file.toAbsolutePath()}"
        val target = PlannerDatabase.Schema.version
        val found = JdbcSqliteDriver(url).use { userVersion(it) }
        if (found in 1 until target) {
            Files.copy(file, file.resolveSibling("${file.fileName}.bak-v$found"), StandardCopyOption.REPLACE_EXISTING)
        }
        val driver = JdbcSqliteDriver(url)
        when {
            found == 0L -> PlannerDatabase.Schema.create(driver)
            found < target -> PlannerDatabase.Schema.migrate(driver, found, target)
        }
        if (found < target) driver.execute(null, "PRAGMA user_version = $target", 0)
        return driver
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
