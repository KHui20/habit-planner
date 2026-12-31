@file:Suppress("MaxLineLength", "LargeClass", "LongMethod", "FunctionNaming", "TooManyFunctions")

package com.kyle.planner.data

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.db.V1Schema
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun userVersionOf(driver: SqlDriver): Long =
    driver
        .executeQuery(null, "PRAGMA user_version", { c ->
            c.next()
            QueryResult.Value(c.getLong(0) ?: 0L)
        }, 0)
        .value

/** Child process that halts the JVM at one step of the upgrade (no exception, no `finally`). */
object TesterStepCrashChild {
    const val EXIT = 137

    private fun die(): Nothing {
        Runtime.getRuntime().halt(EXIT)
        error("unreachable")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val step = args[0]
        val file = Path.of(args[1])
        if (step == "midMigration") {
            // many statements and a tiny cache: pages are spilled, so the kill leaves a hot journal / wal frames
            JvmDriverFactory(file) { driver, from, to ->
                driver.execute(null, "PRAGMA cache_size = 1", 0)
                PlannerDatabase.Schema.migrate(driver, from, to)
                driver.execute(null, "UPDATE item SET title = 'half migrated'", 0)
                repeat(1500) { driver.execute(null, "INSERT INTO item(id, kind, title) VALUES ('h$it', 'TASK', '${"x".repeat(200)}')", 0) }
                die()
            }.create()
            return
        }
        val real = fileBackedDatabase(file.toString())
        val dying =
            object : DatabaseFile by real {
                override fun writeMarker(text: String) {
                    if (step == "afterBackup") die()
                    real.writeMarker(text)
                    if (step == "afterMarker") die()
                }

                override fun clearMarker() {
                    if (step == "afterCommit") die()
                    real.clearMarker()
                }
            }
        val current = PlannerDatabase.Schema.version
        MigrationGuard(dying).open(1, current) {
            val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
            object : TransacterImpl(driver) {}.transaction {
                PlannerDatabase.Schema.migrate(driver, 1, current)
                driver.execute(null, "PRAGMA user_version = $current", 0)
            }
            driver
        }
    }
}

/** Tester (T-028 round 2): kill the upgrade at every step, and attack recover(), the marker, `.prev` and the restore. */
class TesterRecoveryAttackTest {
    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("tester-r2-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private val expected = (1..50).map { "row %02d".format(it) }

    private fun v1File(
        dir: Path,
        wal: Boolean = false,
    ): Path {
        val file = dir.resolve("planner.db")
        JdbcSqliteDriver("jdbc:sqlite:$file").let {
            V1Schema.create(it)
            it.close()
        }
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            val statement = connection.createStatement()
            if (wal) statement.execute("PRAGMA journal_mode=WAL")
            expected.forEachIndexed { i, title ->
                statement.execute("INSERT INTO item(id, kind, title) VALUES ('id%02d', 'TASK', '$title')".format(i))
            }
        }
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

    private fun kill(
        step: String,
        file: Path,
    ) {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val log = file.resolveSibling("child.log").toFile()
        val process =
            ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), TesterStepCrashChild::class.java.name, step, file.toString())
                .redirectErrorStream(true)
                .redirectOutput(log)
                .start()
        assertTrue(process.waitFor(90, TimeUnit.SECONDS), "child hung")
        assertEquals(TesterStepCrashChild.EXIT, process.exitValue(), log.readText())
    }

    /** The next launch is complete and correct, and later user data is never rolled back by a left-over marker. */
    private fun assertLaunchesCorrectlyAndKeepsLaterData(file: Path) {
        var driver = JvmDriverFactory(file).create()
        assertEquals(4, userVersionOf(driver))
        assertEquals(expected, titles(driver))
        assertFalse(Files.exists(file.resolveSibling("planner.db.migrating")), "marker left behind")
        driver.execute(null, "INSERT INTO item(id, kind, title) VALUES ('zz', 'TASK', 'added after the upgrade')", 0)
        driver.close()
        repeat(2) {
            driver = JvmDriverFactory(file).create()
            assertEquals(expected + "added after the upgrade", titles(driver))
            driver.close()
        }
    }

    private fun killAt(
        step: String,
        wal: Boolean = false,
    ) = inTempDir { dir ->
        val file = v1File(dir, wal)
        kill(step, file)
        assertLaunchesCorrectlyAndKeepsLaterData(file)
        val backup = dir.resolve("planner.db.bak-v1")
        JdbcSqliteDriver("jdbc:sqlite:$backup").let {
            assertEquals(1, userVersionOf(it), "the backup is the old version")
            assertEquals(expected, titles(it))
            it.close()
        }
    }

    @Test
    fun killedAfterTheBackupBeforeTheMarker() = killAt("afterBackup")

    @Test
    fun killedAfterTheMarkerBeforeTheMigration() = killAt("afterMarker")

    @Test
    fun killedInTheMiddleOfTheMigrationWithAHotJournal() =
        inTempDir { dir ->
            val file = v1File(dir)
            kill("midMigration", file)
            val journal = dir.resolve("planner.db-journal")
            assertTrue(Files.exists(journal) && Files.size(journal) > 0, "the kill was meant to leave a hot journal")
            assertLaunchesCorrectlyAndKeepsLaterData(file)
        }

    @Test
    fun killedInTheMiddleOfTheMigrationInWalMode() = killAt("midMigration", wal = true)

    @Test
    fun killedAfterTheCommitBeforeTheMarkerIsRemoved() = killAt("afterCommit")

    // ---------- states inside restore() ----------

    private fun interruptedRestore(
        dir: Path,
        damage: (Path) -> Unit,
    ) {
        val file = v1File(dir)
        Files.copy(file, dir.resolve("planner.db.bak-v1"))
        Files.write(dir.resolve("planner.db.migrating"), "1".toByteArray())
        damage(file)
        assertLaunchesCorrectlyAndKeepsLaterData(file)
    }

    @Test
    fun killedDuringRestoreAfterTheStaleFilesWereDeleted() =
        inTempDir { dir ->
            interruptedRestore(dir) { file ->
                Files.write(file, ByteArray(4096) { 5 })
                Files.write(dir.resolve("planner.db.bak-v1.tmp"), byteArrayOf(1))
            }
        }

    @Test
    fun aMissingDatabaseWithAMarkerIsRestored() = inTempDir { dir -> interruptedRestore(dir) { Files.delete(it) } }

    @Test
    fun staleWalAndJournalOfTheDamagedDatabaseAreNotAppliedToTheRestoredOne() =
        inTempDir { dir ->
            val other = Files.createDirectories(dir.resolve("other"))
            val foreign = v1File(other)
            interruptedRestore(dir) { file ->
                DriverManager.getConnection("jdbc:sqlite:$foreign").use { connection ->
                    val statement = connection.createStatement()
                    statement.execute("PRAGMA journal_mode=WAL")
                    statement.execute("UPDATE item SET title = 'from a stale wal'")
                    Files.copy(foreign.resolveSibling("planner.db-wal"), file.resolveSibling("planner.db-wal"))
                }
                Files.write(file.resolveSibling("planner.db-journal"), ByteArray(512) { 9 })
            }
        }

    // ---------- backup copies and the missing-database rule ----------

    @Test
    fun aBackupThatFailsKeepsTheEarlierGoodCopyAndDoesNotMigrate() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            Files.write(dir.resolve("planner.db.bak-v1"), original)
            Files.createDirectories(dir.resolve("planner.db.tmp").resolve("occupied")) // the new copy cannot be staged
            val failure = assertFailsWith<MigrationFailedException> { JvmDriverFactory(file) { _, _, _ -> error("must not run") }.create() }
            assertEquals(MigrationOutcome.NOT_STARTED, failure.outcome)
            assertContentEquals(original, Files.readAllBytes(file))
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1.prev")))
            assertFalse(Files.exists(dir.resolve("planner.db.migrating")))
        }

    @Test
    fun aFreshInstallInAFolderThatDoesNotExistYetOpensAndReopens() =
        inTempDir { dir ->
            val file = dir.resolve("a/b/planner.db")
            JvmDriverFactory(file).create().close()
            JvmDriverFactory(file).create().let {
                assertEquals(4, userVersionOf(it))
                it.close()
            }
            val left = requireNotNull(file.parent.toFile().list()).filterNot { it.endsWith("-journal") }
            assertEquals(listOf("planner.db"), left)
        }

    @Test
    fun aMarkerWithoutItsBackupShowsTheErrorAndChangesNothing() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            Files.write(dir.resolve("planner.db.migrating"), "1".toByteArray())
            repeat(2) { assertFailsWith<DatabaseOpenException> { JvmDriverFactory(file).create() } }
            assertContentEquals(original, Files.readAllBytes(file))
        }
}
