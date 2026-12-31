package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.db.PlannerDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** The child process of the kill test: it dies after the first statement of the 2 -> 3 migration. */
object KilledInV3MigrationChild {
    const val EXIT = 141

    @JvmStatic
    fun main(args: Array<String>) {
        JdbcSqliteDriver("jdbc:sqlite::memory:").close() // load the driver before the upgrade starts
        JvmDriverFactory(Path.of(args[0])) { driver, _, _ ->
            driver.execute(null, "ALTER TABLE project ADD COLUMN external_id TEXT", 0)
            Runtime.getRuntime().halt(EXIT)
        }.create()
    }
}

private typealias Rows = List<Map<String, String?>>

/**
 * T-017, D24: the golden databases of the released schema (v2, what 0.1.1 has on the phone) and of v1 pass through v3
 * in the real driver factory with every row unchanged in every old column, the new columns NULL, and a backup made.
 */
class GoldenV3MigrationTest {
    private val current = PlannerDatabase.Schema.version.toString()

    private val added =
        mapOf(
            "project" to setOf("external_id", "notes"),
            "item" to setOf("external_id", "done_override", "reminder_minutes_before"),
            // v4 (T-036), which the factory runs straight after
            "schedule" to
                setOf("title", "notes", "default_start_time", "default_minutes", "reminder_minutes_before", "target_minutes"),
            "occurrence" to setOf("title", "notes", "reminder_minutes_before", "target_minutes"),
        )

    private fun fixture(version: Int): ByteArray =
        assertNotNull(javaClass.classLoader.getResource("golden/v$version/planner.db")).readBytes()

    private fun inCopyOf(
        version: Int,
        block: (Path) -> Unit,
    ) {
        val dir = Files.createTempDirectory("golden-v3-")
        try {
            block(dir.resolve("planner.db").also { Files.write(it, fixture(version)) })
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun SqlDriver.strings(
        sql: String,
        columns: Int,
    ): List<List<String?>> =
        executeQuery(null, sql, { cursor ->
            val rows = mutableListOf<List<String?>>()
            while (cursor.next().value) rows += List(columns) { cursor.getString(it) }
            QueryResult.Value(rows)
        }, 0).value

    private fun <T> open(
        file: Path,
        block: (SqlDriver) -> T,
    ): T {
        val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
        try {
            return block(driver)
        } finally {
            driver.close()
        }
    }

    private fun tables(file: Path): Map<String, Rows> =
        open(file) { driver ->
            driver
                .strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", 1)
                .map { it[0]!! }
                .associateWith { table ->
                    val columns = driver.strings("SELECT name FROM pragma_table_info('$table') ORDER BY cid", 1).map { it[0]!! }
                    driver.strings("SELECT ${columns.joinToString()} FROM $table ORDER BY rowid", columns.size).map {
                        columns.zip(it).toMap()
                    }
                }
        }

    private fun version(file: Path) = open(file) { it.strings("PRAGMA user_version", 1)[0][0] }

    private fun assertOnlyColumnsWereAdded(
        before: Map<String, Rows>,
        after: Map<String, Rows>,
    ) {
        assertEquals(before.keys, after.keys)
        for ((table, rows) in before) {
            val new = added[table].orEmpty()
            val now = after.getValue(table)
            assertEquals(rows, now.map { it - new }, "$table: an old row or value changed")
            now.forEach { row ->
                for (column in new) assertEquals(true, column in row && row[column] == null, "$table.$column must be NULL")
            }
        }
    }

    private fun upgrade(from: Int) =
        inCopyOf(from) { file ->
            assertEquals(from.toString(), version(file))
            // v1 has no occurrence.pushed; the 1 -> 2 step adds it
            val before =
                tables(file).mapValues { (table, rows) ->
                    if (from == 1 && table == "occurrence") rows.map { it + ("pushed" to "[]") } else rows
                }

            JvmDriverFactory(file).create().close()

            assertEquals(current, version(file))
            assertOnlyColumnsWereAdded(before, tables(file))
            assertContentEquals(fixture(from), Files.readAllBytes(file.resolveSibling("planner.db.bak-v$from")))
            assertEquals(
                listOf("planner.db", "planner.db.bak-v$from"),
                file.parent
                    .toFile()
                    .list()!!
                    .sorted(),
            )
        }

    @Test
    fun theReleasedV2DatabaseMigratesWithEveryRowUnchangedAndABackup() = upgrade(2)

    @Test
    fun aV1DatabaseMigratesWithEveryRowUnchangedAndABackup() = upgrade(1)

    @Test
    fun aFailureAfterAllNewColumnsPutsTheV2FileBackByteForByte() =
        inCopyOf(2) { file ->
            val failing =
                JvmDriverFactory(file) { driver, from, to ->
                    PlannerDatabase.Schema.migrate(driver, from, to)
                    error("injected")
                }
            val failure = assertFailsWith<MigrationFailedException> { failing.create() }
            assertEquals(MigrationOutcome.RESTORED, failure.outcome)
            assertEquals("planner.db.bak-v2", failure.backupName)
            assertContentEquals(fixture(2), Files.readAllBytes(file))

            JvmDriverFactory(file).create().close()
            assertEquals(current, version(file))
        }

    @Test
    fun killedDuringTheV3MigrationTheNextStartUpgradesTheSameData() =
        inCopyOf(2) { file ->
            val before = tables(file)
            val java = File(System.getProperty("java.home"), "bin/java").path
            val log = file.resolveSibling("child.log").toFile()
            val child = KilledInV3MigrationChild::class.java.name
            val process =
                ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), child, file.toString())
                    .redirectErrorStream(true)
                    .redirectOutput(log)
                    .start()
            assertEquals(true, process.waitFor(60, TimeUnit.SECONDS), "child hung")
            assertEquals(KilledInV3MigrationChild.EXIT, process.exitValue(), log.readText())
            log.delete()

            JvmDriverFactory(file).create().close()

            assertEquals(current, version(file))
            assertOnlyColumnsWereAdded(before, tables(file))
            assertContentEquals(fixture(2), Files.readAllBytes(file.resolveSibling("planner.db.bak-v2")))
        }
}
