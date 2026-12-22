@file:Suppress("MaxLineLength", "LargeClass", "LongMethod", "FunctionNaming", "TooManyFunctions")

package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.db.V1Schema
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties
import java.util.concurrent.TimeUnit
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Child process for the "process dies mid-migration" tests: runs the real 1 -> 2 migration through
 * [JvmDriverFactory] and halts the JVM inside it (no exception, no `finally`, like a kill or a power cut).
 */
object TesterCrashChild {
    const val EXIT = 137

    @JvmStatic
    fun main(args: Array<String>) {
        JvmDriverFactory(Path.of(args[0])) { driver, from, to ->
            PlannerDatabase.Schema.migrate(driver, from, to)
            Runtime.getRuntime().halt(EXIT)
        }.create()
    }
}

/** Tester (T-028): attacks on the D24 backup / restore. `@Ignore`d tests reproduce open defects. */
class TesterMigrationSafetyTest {
    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("tester-d24-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun jdbc(file: Path) = JdbcSqliteDriver("jdbc:sqlite:$file")

    private fun <T : SqlDriver> T.use(block: (T) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }

    private fun titles(driver: SqlDriver): List<String> =
        driver
            .executeQuery(null, "SELECT title FROM item ORDER BY id", { cursor ->
                val rows = mutableListOf<String>()
                while (cursor.next().value) rows += cursor.getString(0).orEmpty()
                QueryResult.Value(rows)
            }, 0)
            .value

    private fun titlesOf(file: Path): List<String> {
        var out = emptyList<String>()
        jdbc(file).use { out = titles(it) }
        return out
    }

    private val expected = (1..50).map { "row %02d".format(it) }

    private fun insertRows(driver: SqlDriver) =
        expected.forEachIndexed { i, title ->
            driver.execute(null, "INSERT INTO item(id, kind, title) VALUES ('id%02d', 'TASK', '$title')".format(i), 0)
        }

    private fun v1File(dir: Path): Path {
        val file = dir.resolve("planner.db")
        jdbc(file).use {
            V1Schema.create(it)
            insertRows(it)
        }
        return file
    }

    private val brokenMigration: (SqlDriver, Long, Long) -> Unit = { driver, _, _ ->
        driver.execute(null, "UPDATE item SET title = 'broken' WHERE id < 'id25'", 0)
        driver.execute(null, "DELETE FROM item WHERE id >= 'id40'", 0)
        driver.execute(null, "ALTER TABLE occurrence ADD COLUMN half_done TEXT", 0)
        error("injected migration failure")
    }

    @Test
    fun partialRowChangesAreUndoneByTheRestore() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            val failure = assertFailsWith<MigrationFailedException> { JvmDriverFactory(file, brokenMigration).create() }
            assertTrue(failure.restored)
            assertContentEquals(original, Files.readAllBytes(file))
            assertEquals(expected, titlesOf(file))
        }

    /** Database + uncheckpointed WAL as a killed process leaves them: the rows exist only in `-wal`. */
    private fun walOnlyV1(dir: Path): Path {
        val live = Files.createDirectories(dir.resolve("live")).resolve("planner.db")
        val state = Files.createDirectories(dir.resolve("state")).resolve("planner.db")
        jdbc(live).use { V1Schema.create(it) }
        DriverManager.getConnection("jdbc:sqlite:$live").use { connection ->
            val statement = connection.createStatement()
            statement.execute("PRAGMA journal_mode=WAL")
            statement.execute("PRAGMA wal_autocheckpoint=0")
            expected.forEachIndexed { i, title ->
                statement.execute("INSERT INTO item(id, kind, title) VALUES ('id%02d', 'TASK', '$title')".format(i))
            }
            Files.copy(live, state)
            Files.copy(live.resolveSibling("planner.db-wal"), state.resolveSibling("planner.db-wal"))
        }
        val mainAlone = dir.resolve("mainalone.db")
        Files.copy(state, mainAlone)
        assertTrue(runCatching { titlesOf(mainAlone) }.getOrDefault(emptyList()).isEmpty(), "rows must live only in the WAL")
        return state
    }

    @Test
    fun rowsLivingOnlyInTheWalSurviveAFailedMigration() =
        inTempDir { dir ->
            val file = walOnlyV1(dir)
            assertFailsWith<MigrationFailedException> { JvmDriverFactory(file, brokenMigration).create() }
            assertEquals(expected, titlesOf(file))
        }

    @Test
    fun rowsLivingOnlyInTheWalSurviveASuccessfulMigration() =
        inTempDir { dir ->
            val file = walOnlyV1(dir)
            JvmDriverFactory(file).create().use { assertEquals(expected, titles(it)) }
            assertEquals(expected, titlesOf(file.resolveSibling("planner.db.bak-v1")))
        }

    /** The Android actual of the file access runs the same code; here it is given a WAL state that nothing has checkpointed. */
    @Test
    fun walOnlyRowsSurviveBackupAndRestoreWithoutAnyCheckpoint() =
        inTempDir { dir ->
            val file = walOnlyV1(dir)
            val access = fileBackedDatabase(file.toString())
            assertFailsWith<MigrationFailedException> {
                MigrationGuard(access).open(1, 2) {
                    Files.write(file, byteArrayOf(1, 2, 3))
                    Files.delete(file.resolveSibling("planner.db-wal"))
                    error("boom")
                }
            }
            assertEquals(expected, titlesOf(file))
        }

    @Test
    fun migrationDoesNotRunWhenTheBackupCannotBeWritten() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            // a non-empty directory where the backup file should go: the copy fails
            Files.createDirectories(dir.resolve("planner.db.bak-v1").resolve("occupied"))
            var migrated = false
            val result = runCatching { JvmDriverFactory(file) { _, _, _ -> migrated = true }.create() }
            assertTrue(result.isFailure)
            assertFalse(migrated, "no migration without a backup")
            assertContentEquals(original, Files.readAllBytes(file))
        }

    @Test
    fun newerDatabaseIsNeitherBackedUpNorModified() =
        inTempDir { dir ->
            val file = dir.resolve("planner.db")
            JvmDriverFactory(file).create().use {
                insertRows(it)
                it.execute(null, "PRAGMA user_version = 3", 0)
            }
            val original = Files.readAllBytes(file)
            JvmDriverFactory(file) { _, _, _ -> error("must not migrate") }.create().close()
            assertContentEquals(original, Files.readAllBytes(file))
            assertFalse(Files.exists(dir.resolve("planner.db.bak-v3")))
        }

    // ---------- defects ----------

    private fun killedMidMigration(file: Path) {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val log = file.resolveSibling("child.log").toFile()
        val process =
            ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), TesterCrashChild::class.java.name, file.toString())
                .redirectErrorStream(true)
                .redirectOutput(log)
                .start()
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "child hung")
        assertEquals(TesterCrashChild.EXIT, process.exitValue(), log.readText())
    }

    @Ignore("Tester T-028 F-8: desktop migration is not transactional and the next launch overwrites the good backup")
    @Test
    fun processDeathMidMigrationKeepsTheGoodBackupAndTheAppOpensAgain() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            killedMidMigration(file)
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")), "backup after the kill")

            val nextLaunch = runCatching { JvmDriverFactory(file).create().close() }

            val backupKept = original.contentEquals(Files.readAllBytes(dir.resolve("planner.db.bak-v1")))
            assertTrue(
                backupKept && nextLaunch.isSuccess,
                "next launch: backup still the original=$backupKept, opened=${nextLaunch.isSuccess} " +
                    "(${nextLaunch.exceptionOrNull()?.message})",
            )
        }

    @Ignore("Tester T-028 F-9: after a failed restore the next launch overwrites the only good copy with the damaged file")
    @Test
    fun aFailedRestoreDoesNotCostTheOnlyGoodBackupOnTheNextLaunch() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            val real = fileBackedDatabase(file.toString())
            val restoreFails =
                object : DatabaseFile by real {
                    override fun restore(backupName: String) = error("disk full")
                }
            val breaking = { jdbc(file).let { d -> d.use { it.execute(null, "UPDATE item SET title = 'damaged'", 0) } } }
            val first =
                assertFailsWith<MigrationFailedException> {
                    MigrationGuard(restoreFails).open(1, 2) {
                        breaking()
                        error("boom")
                    }
                }
            assertFalse(first.restored)
            // next launch: same version, migration fails again (e.g. on the damaged file)
            assertFailsWith<MigrationFailedException> { MigrationGuard(real).open(1, 2) { error("boom again") } }
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")), "the message promised an untouched copy")
        }

    /** A restore killed while copying leaves a prefix of the file. It does not open, but the backup stays (passes). */
    @Test
    fun aCutDatabaseFileDoesNotReplaceTheGoodBackup() =
        inTempDir { dir ->
            val file = v1File(dir)
            val original = Files.readAllBytes(file)
            Files.copy(file, dir.resolve("planner.db.bak-v1"), StandardCopyOption.REPLACE_EXISTING)
            // Files.copy(REPLACE_EXISTING) deletes the target and writes it again: a kill in between leaves a prefix
            Files.write(file, original.copyOf(original.size / 2))
            runCatching { JvmDriverFactory(file).create().close() }
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")))
        }

    @Ignore("Tester T-028 F-9: a kill between restore's delete and copy gives a silently empty database on the next launch")
    @Test
    fun aMissingDatabaseBesideABackupIsNotSilentlyReplacedByAnEmptyOne() =
        inTempDir { dir ->
            val file = v1File(dir)
            Files.move(file, dir.resolve("planner.db.bak-v1"))
            val opened = runCatching { JvmDriverFactory(file).create() }
            val rows = opened.map { d -> titles(d).also { d.close() } }
            assertTrue(rows.isFailure || rows.getOrThrow() == expected, "opened with ${rows.getOrNull()?.size} rows")
        }

    // ---------- SQLite behaviour behind the Android version pre-read ----------

    /** A v2 database as a process killed in the middle of a write leaves it (rollback journal, TRUNCATE as on Android). */
    private fun hotJournalState(dir: Path): Path {
        val live = Files.createDirectories(dir.resolve("live")).resolve("planner.db")
        val state = Files.createDirectories(dir.resolve("state")).resolve("planner.db")
        JvmDriverFactory(live).create().use { insertRows(it) }
        DriverManager.getConnection("jdbc:sqlite:$live").use { connection ->
            val statement = connection.createStatement()
            statement.execute("PRAGMA journal_mode=TRUNCATE")
            statement.execute("PRAGMA cache_size=1")
            connection.autoCommit = false
            statement.execute("UPDATE item SET title = 'uncommitted'")
            repeat(2000) { statement.execute("INSERT INTO item(id, kind, title) VALUES ('u$it', 'TASK', '${"x".repeat(200)}')") }
            Files.copy(live, state)
            Files.copy(live.resolveSibling("planner.db-journal"), state.resolveSibling("planner.db-journal"))
            connection.rollback()
        }
        return state
    }

    /**
     * Evidence for F-7 (`AndroidDriverFactory.storedVersion` opens with OPEN_READONLY): SQLite cannot roll back a hot
     * journal on a read-only connection, so `PRAGMA user_version` throws. This passes; it states SQLite behaviour.
     */
    @Test
    fun readOnlyVersionReadThrowsOnAHotJournal() =
        inTempDir { dir ->
            val file = hotJournalState(dir)
            // xerial's open_mode 1 = SQLITE_OPEN_READONLY, what Android uses for SQLiteDatabase.OPEN_READONLY
            val readOnly = Properties().apply { setProperty("open_mode", "1") }
            val failure =
                assertFailsWith<SQLException> {
                    DriverManager.getConnection("jdbc:sqlite:$file", readOnly).use {
                        it.createStatement().executeQuery("PRAGMA user_version").next()
                    }
                }
            assertTrue("READONLY" in failure.message.orEmpty() || "readonly" in failure.message.orEmpty(), failure.message)
        }

    /** The read-write open (desktop factory, and 0.1.0 on Android) recovers the same state. */
    @Test
    fun readWriteOpenRollsBackAHotJournal() =
        inTempDir { dir ->
            val file = hotJournalState(dir)
            JvmDriverFactory(file).create().use { assertEquals(expected, titles(it)) }
        }
}
