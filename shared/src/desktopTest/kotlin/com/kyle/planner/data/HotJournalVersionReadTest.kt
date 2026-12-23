package com.kyle.planner.data

import com.kyle.planner.db.PlannerDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * F-7: `AndroidDriverFactory.storedVersion` reads `user_version` before the real open. That read must use a read-write
 * connection (SQLITE_OPEN_READWRITE, no CREATE), because a read-only one cannot roll back the hot journal a killed
 * process leaves. A real Android SQLite is not available on the host, so this checks the SQLite behaviour behind the
 * two open modes, with the same flags `SQLiteDatabase.openDatabase` maps to (OPEN_READWRITE -> 2, OPEN_READONLY -> 1).
 */
class HotJournalVersionReadTest {
    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("hot-journal-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun mode(openMode: Int) = Properties().apply { setProperty("open_mode", openMode.toString()) }

    private fun version(
        file: Path,
        openMode: Int,
    ): Int =
        DriverManager.getConnection("jdbc:sqlite:$file", mode(openMode)).use {
            it
                .createStatement()
                .executeQuery("PRAGMA user_version")
                .getInt(1)
        }

    /** A current-schema database as a process killed in the middle of a commit leaves it: file plus a hot `-journal` (TRUNCATE mode). */
    private fun hotJournalState(dir: Path): Path {
        val live = Files.createDirectories(dir.resolve("live")).resolve("planner.db")
        val state = Files.createDirectories(dir.resolve("state")).resolve("planner.db")
        JvmDriverFactory(live).create().close()
        DriverManager.getConnection("jdbc:sqlite:$live").use { connection ->
            val statement = connection.createStatement()
            statement.execute("PRAGMA journal_mode=TRUNCATE")
            statement.execute("PRAGMA cache_size=1")
            connection.autoCommit = false
            repeat(2000) { statement.execute("INSERT INTO item(id, kind, title) VALUES ('u$it', 'TASK', '${"x".repeat(200)}')") }
            Files.copy(live, state)
            Files.copy(live.resolveSibling("planner.db-journal"), state.resolveSibling("planner.db-journal"))
            connection.rollback()
        }
        return state
    }

    @Test
    fun readOnlyReadFailsOnAHotJournalButReadWriteRecoversIt() =
        inTempDir { dir ->
            val readOnly = hotJournalState(dir.resolve("a"))
            assertFailsWith<SQLException> { version(readOnly, openMode = 1) }

            val readWrite = hotJournalState(dir.resolve("b"))
            assertEquals(PlannerDatabase.Schema.version.toInt(), version(readWrite, openMode = 2))
            DriverManager.getConnection("jdbc:sqlite:$readWrite", mode(2)).use {
                val rows = it.createStatement().executeQuery("SELECT count(*) FROM item")
                assertEquals(0, rows.getInt(1), "the uncommitted rows were rolled back, not applied")
            }
        }

    @Test
    fun readWriteWithoutCreateNeverCreatesAMissingFile() =
        inTempDir { dir ->
            val missing = dir.resolve("planner.db")
            assertFailsWith<SQLException> { version(missing, openMode = 2) }
            assertFalse(Files.exists(missing))
            assertTrue(dir.toFile().list()!!.isEmpty())
        }
}
