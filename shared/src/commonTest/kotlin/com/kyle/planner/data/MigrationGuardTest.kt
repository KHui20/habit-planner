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
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** D24 rules of [MigrationGuard] with an in-memory file: runs on the desktop and on the Android host. */
class MigrationGuardTest {
    private class MemoryFile(
        override val name: String = "planner.db",
        var bytes: String = "original",
    ) : DatabaseFile {
        val copies = mutableMapOf<String, String>()
        var restoreFails = false

        override fun backup(backupName: String) {
            copies[backupName] = bytes
        }

        override fun restore(backupName: String) {
            check(!restoreFails) { "disk full" }
            bytes = copies.getValue(backupName)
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
                file.bytes = "migrated"
                driver()
            }
        assertTrue(result is StubDriver)
        assertEquals("migrated", file.bytes)
        assertEquals(mapOf("planner.db.bak-v1" to "original"), file.copies)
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
        assertTrue("boom" in failure.message.orEmpty() && "restored" in failure.message.orEmpty())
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
        assertEquals("original", file.copies["planner.db.bak-v1"])
        assertEquals(1, failure.cause?.suppressed?.size)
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
}
