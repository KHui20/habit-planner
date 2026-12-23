package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.db.V1Schema
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D24 on the desktop driver: backup before a migration, restore when it throws, nothing for a current database. */
class JvmDriverFactoryBackupTest {
    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("backup-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun v1File(dir: Path): Path {
        val file = dir.resolve("planner.db")
        val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
        V1Schema.create(driver)
        driver.execute(null, "INSERT INTO item(id, kind, title) VALUES ('a', 'TASK', 'Write report')", 0)
        driver.execute(null, "PRAGMA user_version = 1", 0)
        driver.close()
        return file
    }

    private fun titles(driver: SqlDriver): List<String> =
        driver
            .executeQuery(null, "SELECT title FROM item ORDER BY id", { cursor ->
                val rows = mutableListOf<String>()
                while (cursor.next().value) rows += cursor.getString(0).orEmpty()
                QueryResult.Value(rows)
            }, 0)
            .value

    @Test
    fun failedMigrationRestoresTheOriginalBytes() {
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            val failing =
                JvmDriverFactory(file) { driver, _, _ ->
                    driver.execute(null, "ALTER TABLE occurrence ADD COLUMN half_done TEXT", 0)
                    driver.execute(null, "UPDATE item SET title = 'changed by a broken migration'", 0)
                    error("injected migration failure")
                }
            val failure = assertFailsWith<MigrationFailedException> { failing.create() }
            assertTrue(failure.restored)
            assertEquals("planner.db.bak-v1", failure.backupName)
            assertContentEquals(original, Files.readAllBytes(file), "database file is byte-identical to before")
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")))

            // the restored file still opens and migrates normally afterwards
            val driver = JvmDriverFactory(file).create()
            try {
                assertEquals(listOf("Write report"), titles(driver))
            } finally {
                driver.close()
            }
        }
    }

    @Test
    fun successfulMigrationLeavesTheBackupOfTheOldFile() {
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            JvmDriverFactory(file).create().close()
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")))
        }
    }

    @Test
    fun currentDatabaseMakesNoBackupAndIsNotRewritten() {
        inTempDir { dir ->
            val file = dir.resolve("planner.db")
            JvmDriverFactory(file).create().use { it.execute(null, "INSERT INTO item(id, kind, title) VALUES ('a', 'TASK', 'x')", 0) }
            val before = Files.readAllBytes(file)
            val reopen =
                JvmDriverFactory(file) { _, _, _ -> error("no migration may run for a current database") }.create()
            try {
                assertEquals(listOf("x"), titles(reopen))
            } finally {
                reopen.close()
            }
            assertContentEquals(before, Files.readAllBytes(file))
            assertEquals(listOf("planner.db"), dir.toFile().list()!!.filter { !it.endsWith("-journal") })
            assertFalse(Files.exists(dir.resolve("planner.db.bak-v${PlannerDatabase.Schema.version}")))
        }
    }

    private inline fun <T : SqlDriver> T.use(block: (T) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }
}
