package com.kyle.planner.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** D24 rules of [MigrationGuard] with an in-memory file: runs on the desktop and on the Android host. */
class MigrationGuardTest {
    /** In-memory files: the database, its backups, a marker. Failures can be switched on per operation. */
    private class MemoryFile(
        override val name: String = "planner.db",
        var bytes: String? = "original",
    ) : DatabaseFile {
        val copies = mutableMapOf<String, String>()
        var marker: String? = null
        var restoreFails = false
        var backupFails = false
        var restoreCalls = 0

        override fun exists() = bytes != null

        override fun hasBackups() = copies.isNotEmpty()

        override fun backup(backupName: String) {
            check(!backupFails) { "disk full" }
            copies[backupName] = bytes!!
        }

        override fun restore(backupName: String) {
            restoreCalls++
            check(!restoreFails) { "disk full" }
            bytes = copies.getValue(backupName)
        }

        override fun writeMarker(text: String) {
            marker = text
        }

        override fun readMarker() = marker

        override fun clearMarker() {
            marker = null
        }
    }

    private fun driver(): SqlDriver = StubDriver()

    /** A driver nobody queries: the guard only hands it back. */
    private class StubDriver : SqlDriver {
        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> = error("unused")

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> = error("unused")

        override fun newTransaction(): QueryResult<Transacter.Transaction> = error("unused")

        override fun currentTransaction(): Transacter.Transaction? = null

        override fun addListener(
            vararg queryKeys: String,
            listener: Query.Listener,
        ) = Unit

        override fun removeListener(
            vararg queryKeys: String,
            listener: Query.Listener,
        ) = Unit

        override fun notifyListeners(vararg queryKeys: String) = Unit

        override fun close() = Unit
    }

    @Test
    fun migrationBacksUpFirstAndKeepsTheMigratedFile() {
        val file = MemoryFile()
        val result =
            MigrationGuard(file).open(1, 2) {
                assertEquals("original", file.copies["planner.db.bak-v1"], "backup exists before the migration runs")
                assertEquals("1", file.marker, "marker is written before the migration runs")
                file.bytes = "migrated"
                driver()
            }
        assertTrue(result is StubDriver)
        assertEquals("migrated", file.bytes)
        assertEquals(mapOf("planner.db.bak-v1" to "original"), file.copies)
        assertNull(file.marker, "marker is removed after success")
    }

    @Test
    fun failedMigrationRestoresTheOriginalBytesAndSurfacesTheFailure() {
        val file = MemoryFile()
        val cause = IllegalStateException("boom")
        val failure =
            assertFailsWith<MigrationFailedException> {
                MigrationGuard(file).open(1, 2) {
                    file.bytes = "half migrated"
                    throw cause
                }
            }
        assertEquals("original", file.bytes)
        assertTrue(failure.restored)
        assertSame(cause, failure.cause)
        assertEquals(1, failure.fromVersion)
        assertEquals(2, failure.toVersion)
        assertEquals("planner.db.bak-v1", failure.backupName)
        assertEquals(MigrationOutcome.RESTORED, failure.outcome)
        assertTrue("boom" in failure.message.orEmpty() && "identical" in failure.message.orEmpty())
        assertNull(file.marker)
    }

    @Test
    fun failedRestoreIsReportedAndKeepsTheBackup() {
        val file = MemoryFile().also { it.restoreFails = true }
        val failure =
            assertFailsWith<MigrationFailedException> {
                MigrationGuard(file).open(1, 3) {
                    file.bytes = "half migrated"
                    error("boom")
                }
            }
        assertFalse(failure.restored)
        assertEquals(MigrationOutcome.RESTORE_FAILED, failure.outcome)
        assertEquals("original", file.copies["planner.db.bak-v1"])
        assertEquals(1, failure.cause?.suppressed?.size)
        assertEquals("1", file.marker, "the marker stays so the next start restores")
        assertFalse("unchanged" in failure.message.orEmpty() || "untouched" in failure.message.orEmpty())
    }

    @Test
    fun currentNewAndNewerDatabasesMakeNoBackup() {
        for ((found, target) in listOf(0L to 2L, 2L to 2L, 3L to 2L)) {
            val file = MemoryFile()
            MigrationGuard(file).open(found, target) { driver() }
            assertTrue(file.copies.isEmpty(), "found=$found target=$target")
            assertEquals("original", file.bytes)
        }
    }

    @Test
    fun failureWithoutMigrationIsNotWrapped() {
        val file = MemoryFile()
        assertFailsWith<IllegalStateException> { MigrationGuard(file).open(2, 2) { error("disk error") } }
        assertTrue(file.copies.isEmpty())
    }

    @Test
    fun nextStartRestoresAfterAFailedRestoreBeforeAnythingElse() {
        val file = MemoryFile().also { it.restoreFails = true }
        assertFailsWith<MigrationFailedException> {
            MigrationGuard(file).open(1, 2) {
                file.bytes = "damaged"
                error("boom")
            }
        }
        file.restoreFails = false
        // next launch: even when the second migration fails, the backup must still hold the original afterwards
        assertFailsWith<MigrationFailedException> { MigrationGuard(file).open(1, 2) { error("boom again") } }
        assertEquals("original", file.copies["planner.db.bak-v1"])
        assertEquals("original", file.bytes)
        assertNull(file.marker)
    }

    @Test
    fun interruptedMigrationIsRestoredByRecoverBeforeTheVersionIsRead() {
        val file = MemoryFile(bytes = "half migrated")
        file.copies["planner.db.bak-v1"] = "original"
        file.marker = "1"
        var versionRead = false
        val result =
            MigrationGuard(file).create(2, {
                versionRead = true
                assertEquals("original", file.bytes)
                2L
            }) { StubDriver() }
        assertTrue(result is StubDriver && versionRead)
        assertNull(file.marker)
        assertEquals("original", file.bytes)
    }

    @Test
    fun missingDatabaseBesideABackupIsReportedNotReplacedByAnEmptyOne() {
        val file = MemoryFile(bytes = null)
        file.copies["planner.db.bak-v1"] = "original"
        var opened = false
        val failure =
            assertFailsWith<DatabaseOpenException> {
                MigrationGuard(file).create(2, { 0L }) {
                    opened = true
                    StubDriver()
                }
            }
        assertFalse(opened)
        assertTrue("missing" in failure.message.orEmpty())
        assertEquals(mapOf("planner.db.bak-v1" to "original"), file.copies)
    }

    @Test
    fun failedBackupDoesNotMigrateAndIsReported() {
        val file = MemoryFile().also { it.backupFails = true }
        var migrated = false
        val failure =
            assertFailsWith<MigrationFailedException> {
                MigrationGuard(file).open(1, 2) {
                    migrated = true
                    StubDriver()
                }
            }
        assertFalse(migrated)
        assertEquals(MigrationOutcome.NOT_STARTED, failure.outcome)
        assertEquals(0, file.restoreCalls)
        assertNull(file.marker)
        assertEquals("original", file.bytes)
    }

    @Test
    fun failingVersionReadIsAnErrorScreenNotACrash() {
        val file = MemoryFile()
        val failure = assertFailsWith<DatabaseOpenException> { MigrationGuard(file).create(2, { error("unreadable") }) { StubDriver() } }
        assertTrue("unreadable" in failure.message.orEmpty())
    }
}
