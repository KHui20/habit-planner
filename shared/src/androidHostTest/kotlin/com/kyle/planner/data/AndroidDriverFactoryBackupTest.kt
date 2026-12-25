package com.kyle.planner.data

import app.cash.sqldelight.db.SqlDriver
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D24 on the Android driver, run on the host: the factory's own wiring ([MigrationGuard] + file access) with the
 * SQLite parts injected, since a real `AndroidSqliteDriver` needs a device. The injected `open` plays the part of a
 * migration that damages the file and then throws.
 */
class AndroidDriverFactoryBackupTest {
    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("android-backup-test-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun factory(
        file: Path,
        version: Long,
        open: () -> SqlDriver,
    ) = AndroidDriverFactory(fileBackedDatabase(file.toString()), { version }, open)

    @Test
    fun failedMigrationRestoresTheOriginalBytes() {
        inTempDir { dir ->
            val file = dir.resolve("planner.db")
            val original = ByteArray(5000) { (it * 31).toByte() }
            Files.write(file, original)
            Files.write(dir.resolve("planner.db-journal"), byteArrayOf(1, 2, 3))
            val failing =
                factory(file, version = 1) {
                    Files.write(file, byteArrayOf(9, 9, 9)) // half-migrated file
                    Files.write(dir.resolve("planner.db-wal"), byteArrayOf(7))
                    error("injected migration failure")
                }
            val failure = assertFailsWith<MigrationFailedException> { failing.create() }
            assertTrue(failure.restored)
            assertContentEquals(original, Files.readAllBytes(file))
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v1")))
            assertContentEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(dir.resolve("planner.db-journal")))
            assertFalse(Files.exists(dir.resolve("planner.db-wal")), "stale wal from the failed run is removed")
        }
    }

    @Test
    fun currentDatabaseMakesNoBackupAndIsNotTouched() {
        inTempDir { dir ->
            val file = dir.resolve("planner.db")
            val original = byteArrayOf(4, 5, 6)
            Files.write(file, original)
            var opened = false
            val current =
                factory(file, version = com.kyle.planner.db.PlannerDatabase.Schema.version) {
                    opened = true
                    error("stop after open")
                }
            assertFailsWith<IllegalStateException> { current.create() }
            assertTrue(opened)
            assertContentEquals(original, Files.readAllBytes(file))
            assertEquals(listOf("planner.db"), dir.toFile().list()!!.toList())
        }
    }

    /** F-7: a failing version pre-read (e.g. SQLite refuses the file) shows the error screen instead of crashing. */
    @Test
    fun failingVersionReadSurfacesAsDatabaseOpenExceptionAndTouchesNothing() {
        inTempDir { dir ->
            val file = dir.resolve("planner.db")
            val original = byteArrayOf(1, 2, 3, 4)
            Files.write(file, original)
            val unreadable =
                AndroidDriverFactory(fileBackedDatabase(file.toString()), { error("SQLITE_READONLY_ROLLBACK") }) {
                    error("must not open")
                }
            val failure = assertFailsWith<DatabaseOpenException> { unreadable.create() }
            assertTrue("SQLITE_READONLY_ROLLBACK" in failure.message.orEmpty())
            assertContentEquals(original, Files.readAllBytes(file))
            assertEquals(listOf("planner.db"), dir.toFile().list()!!.toList())
        }
    }

    /** T-023: the reminder receivers open the database only when there is nothing to upgrade or recover. */
    @Test
    fun onlyAnUpToDateDatabaseIsOpenedFromTheBackgroundAndAskingChangesNothing() {
        inTempDir { dir ->
            val file = dir.resolve("planner.db")
            val current = com.kyle.planner.db.PlannerDatabase.Schema.version
            val open = { error("must not be opened") }
            assertFalse(factory(file, version = current, open = open).isCurrent(), "no database yet")
            val original = byteArrayOf(4, 5, 6)
            Files.write(file, original)
            assertTrue(factory(file, version = current, open = open).isCurrent())
            assertFalse(factory(file, version = current - 1, open = open).isCurrent(), "needs the upgrade")
            assertFalse(factory(file, version = current + 1, open = open).isCurrent(), "from a newer build")
            val unreadable = AndroidDriverFactory(fileBackedDatabase(file.toString()), { error("locked") }, open)
            assertFalse(unreadable.isCurrent())
            fileBackedDatabase(file.toString()).writeMarker("2")
            assertFalse(factory(file, version = current, open = open).isCurrent(), "an upgrade was interrupted")
            assertContentEquals(original, Files.readAllBytes(file))
            assertEquals(listOf("planner.db", "planner.db.migrating"), dir.toFile().list()!!.sorted())
        }
    }
}
