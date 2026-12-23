package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.db.V1Schema
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Child process: runs the real 1 -> 2 migration and halts the JVM inside it (a kill or power cut: no `finally`). */
object CrashingMigrationChild {
    const val EXIT = 139

    @JvmStatic
    fun main(args: Array<String>) {
        JvmDriverFactory(Path.of(args[0])) { driver, from, to ->
            PlannerDatabase.Schema.migrate(driver, from, to)
            Runtime.getRuntime().halt(EXIT)
        }.create()
    }
}

/** F-8 and F-9: process death, a failed restore and a missing database never cost the good copy or the data. */
class MigrationRecoveryTest {
    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("recovery-test-")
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
        repeat(50) { driver.execute(null, "INSERT INTO item(id, kind, title) VALUES ('id$it', 'TASK', 'row $it')", 0) }
        driver.execute(null, "PRAGMA user_version = 1", 0)
        driver.close()
        return file
    }

    private fun scalar(
        file: Path,
        sql: String,
    ): String {
        val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
        try {
            return driver.executeQuery(null, sql, { QueryResult.Value(if (it.next().value) it.getString(0).orEmpty() else "") }, 0).value
        } finally {
            driver.close()
        }
    }

    private fun killedMidMigration(file: Path) {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val log = file.resolveSibling("child.log").toFile()
        val process =
            ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), CrashingMigrationChild::class.java.name, file.toString())
                .redirectErrorStream(true)
                .redirectOutput(log)
                .start()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "child hung")
        assertEquals(CrashingMigrationChild.EXIT, process.exitValue(), log.readText())
    }

    @Test
    fun killedMidMigrationLeavesTheOldDatabaseAndTheNextLaunchRestoresAndMigrates() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            killedMidMigration(file)

            // the migration and the version update are ONE transaction: the file still reads as version 1, without `pushed`
            assertEquals("1", scalar(file, "PRAGMA user_version"))
            assertEquals("0", scalar(file, "SELECT count(*) FROM pragma_table_info('occurrence') WHERE name = 'pushed'"))
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")), "good backup after the kill")
            assertNotNull(fileBackedDatabase(file.toString()).readMarker(), "the kill leaves the marker")

            val driver = JvmDriverFactory(file).create()
            driver.close()
            assertEquals(PlannerDatabase.Schema.version.toString(), scalar(file, "PRAGMA user_version"))
            assertEquals("50", scalar(file, "SELECT count(*) FROM item"))
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")), "backup still the original")
            assertEquals(null, fileBackedDatabase(file.toString()).readMarker())
        }

    @Test
    fun failedRestoreIsRetriedAtTheNextLaunchBeforeAnythingElse() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            val real = fileBackedDatabase(file.toString())
            val restoreFails =
                object : DatabaseFile by real {
                    override fun restore(backupName: String) = error("disk full")
                }
            val first =
                assertFailsWith<MigrationFailedException> {
                    MigrationGuard(restoreFails).open(1, 2) {
                        JdbcSqliteDriver("jdbc:sqlite:$file").also { it.execute(null, "UPDATE item SET title = 'damaged'", 0) }.close()
                        error("boom")
                    }
                }
            assertFalse(first.restored)
            assertFalse("unchanged" in first.message.orEmpty() || "untouched" in first.message.orEmpty())

            // next launch: the database is still damaged, yet the real factory restores first and the good copy survives
            JvmDriverFactory(file).create().close()
            assertEquals("row 0", scalar(file, "SELECT title FROM item WHERE id = 'id0'"))
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")))
        }

    @Test
    fun missingDatabaseBesideABackupIsReportedAndNothingIsCreated() =
        inTempDir { dir ->
            val file = v1File(dir)
            Files.move(file, dir.resolve("planner.db.bak-v1"))
            assertFailsWith<DatabaseOpenException> { JvmDriverFactory(file).create() }
            assertFalse(Files.exists(file), "no empty database was created")
        }

    @Test
    fun restoreFromAMissingBackupFailsAndLeavesTheDatabaseAlone() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            assertFailsWith<java.nio.file.NoSuchFileException> { fileBackedDatabase(file.toString()).restore("planner.db.bak-v1") }
            assertContentEquals(original, Files.readAllBytes(file))
            assertEquals(listOf("planner.db"), dir.toFile().list()!!.toList())
        }

    @Test
    fun aNewBackupKeepsTheOlderCopyAsPrevAndWritesNoTemporaryFiles() =
        inTempDir { dir ->
            val file = v1File(dir)
            val access = fileBackedDatabase(file.toString())
            access.backup("planner.db.bak-v1")
            val first = Files.readAllBytes(dir.resolve("planner.db.bak-v1"))
            JdbcSqliteDriver(
                "jdbc:sqlite:$file",
            ).also { it.execute(null, "INSERT INTO item(id, kind, title) VALUES ('x', 'TASK', 'x')", 0) }.close()
            access.backup("planner.db.bak-v1")
            assertContentEquals(first, Files.readAllBytes(dir.resolve("planner.db.bak-v1.prev")))
            assertContentEquals(Files.readAllBytes(file), Files.readAllBytes(dir.resolve("planner.db.bak-v1")))
            assertTrue(dir.toFile().list()!!.none { it.endsWith(".tmp") })
        }

    @Test
    fun backupFailureShowsTheErrorScreenAndDoesNotMigrate() =
        inTempDir { dir ->
            val file = v1File(dir)
            Files.createDirectories(dir.resolve("planner.db.bak-v1").resolve("occupied"))
            var migrated = false
            val failure =
                assertFailsWith<MigrationFailedException> { JvmDriverFactory(file) { _: SqlDriver, _, _ -> migrated = true }.create() }
            assertEquals(MigrationOutcome.NOT_STARTED, failure.outcome)
            assertFalse(migrated)
            assertEquals(null, fileBackedDatabase(file.toString()).readMarker())
        }
}
