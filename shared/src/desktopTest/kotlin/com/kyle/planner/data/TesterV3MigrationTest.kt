@file:Suppress("FunctionNaming", "MaxLineLength")

package com.kyle.planner.data

import app.cash.sqldelight.TransacterImpl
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Child process: the app's upgrade from [args] 2 (the schema version of the file) to the current one, halted at one
 * step (no exception, no `finally`).
 */
object TesterV3CrashChild {
    const val EXIT = 139

    private fun die(): Nothing {
        Runtime.getRuntime().halt(EXIT)
        error("unreachable")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val step = args[0]
        val file = Path.of(args[1])
        val start = args[2].toLong()
        val current = PlannerDatabase.Schema.version
        if (step.startsWith("mid")) {
            JvmDriverFactory(file) { driver, from, to ->
                if (step == "midFirstColumn") {
                    val first = if (start == 2L) "project ADD COLUMN external_id" else "schedule ADD COLUMN title"
                    driver.execute(null, "ALTER TABLE $first TEXT", 0)
                } else {
                    PlannerDatabase.Schema.migrate(driver, from, to)
                }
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
        MigrationGuard(dying).open(start, current) {
            val driver = JdbcSqliteDriver("jdbc:sqlite:$file")
            object : TransacterImpl(driver) {}.transaction {
                PlannerDatabase.Schema.migrate(driver, start, current)
                driver.execute(null, "PRAGMA user_version = $current", 0)
            }
            driver
        }
    }
}

/**
 * Tester (T-017 and T-036, D24): the upgrade of the released databases (v2, and v3 with data in every v3 column)
 * killed at every step, and the schema it ends with.
 */
class TesterV3MigrationTest {
    private fun golden(version: Int): ByteArray = fixture("v$version")

    private fun fixture(name: String): ByteArray = assertNotNull(javaClass.classLoader.getResource("golden/$name/planner.db")).readBytes()

    private fun inTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("tester-v3-")
        try {
            block(dir)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun SqlDriver.strings(
        sql: String,
        columns: Int,
    ): List<List<String?>> =
        executeQuery(null, sql, { c ->
            val rows = mutableListOf<List<String?>>()
            while (c.next().value) rows += List(columns) { c.getString(it) }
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

    private fun tables(file: Path): Map<String, List<Map<String, String?>>> =
        open(file) { d ->
            d.strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", 1).map { it[0]!! }.associateWith { table ->
                val columns = d.strings("SELECT name FROM pragma_table_info('$table') ORDER BY cid", 1).map { it[0]!! }
                d.strings("SELECT ${columns.joinToString()} FROM $table ORDER BY rowid", columns.size).map { columns.zip(it).toMap() }
            }
        }

    private val added =
        mapOf(
            "project" to setOf("external_id", "notes"),
            "item" to setOf("external_id", "done_override", "reminder_minutes_before"),
        )

    private val addedInV4 =
        mapOf(
            "schedule" to
                setOf("title", "notes", "default_start_time", "default_minutes", "reminder_minutes_before", "target_minutes"),
            "occurrence" to setOf("title", "notes", "reminder_minutes_before", "target_minutes"),
        )

    private fun killedAt(
        step: String,
        name: String = "v2",
        start: Int = 2,
    ) = inTempDir { dir ->
        val original = fixture(name)
        val file = dir.resolve("planner.db").also { Files.write(it, original) }
        val before = tables(file)
        if (start == 2) {
            assertTrue(before.getValue("time_entry").any { it["ended_at"] == null && it["deleted"] == "0" }, "a running timer")
            assertTrue(before.getValue("change_log").any { it["applied"] == "0" }, "a pending change-log row")
        } else {
            assertTrue(before.getValue("item").any { it["reminder_minutes_before"] != null }, "a reminder")
            assertTrue(before.getValue("item").any { it["done_override"] != null }, "a done override")
            assertTrue(before.getValue("occurrence").any { it["moved_to"] == it["date"] }, "a deleted day")
        }

        val java = File(System.getProperty("java.home"), "bin/java").path
        val log = dir.resolve("child.log").toFile()
        val process =
            ProcessBuilder(
                java,
                "-cp",
                System.getProperty("java.class.path"),
                TesterV3CrashChild::class.java.name,
                step,
                file.toString(),
                start.toString(),
            ).redirectErrorStream(true)
                .redirectOutput(log)
                .start()
        assertTrue(process.waitFor(90, TimeUnit.SECONDS), "child hung")
        assertEquals(TesterV3CrashChild.EXIT, process.exitValue(), log.readText())
        log.delete()

        repeat(2) {
            JvmDriverFactory(file).create().close()
            val after = tables(file)
            assertEquals("4", open(file) { it.strings("PRAGMA user_version", 1)[0][0] })
            assertEquals(before.keys, after.keys)
            for ((table, rows) in before) {
                val new = addedInV4[table].orEmpty() + if (start == 2) added[table].orEmpty() else emptySet()
                val now = after.getValue(table)
                assertEquals(rows, now.map { it - new }, "$step: $table changed")
                assertTrue(now.all { row -> new.all { it in row && row[it] == null } }, "$step: $table new columns")
            }
            assertContentEquals(original, Files.readAllBytes(dir.resolve("planner.db.bak-v$start")), "$step: the backup")
            assertTrue(!Files.exists(dir.resolve("planner.db.migrating")), "$step: marker left")
        }
    }

    @Test
    fun killedAfterTheBackup() = killedAt("afterBackup")

    @Test
    fun killedAfterTheMarker() = killedAt("afterMarker")

    @Test
    fun killedAfterTheFirstNewColumn() = killedAt("midFirstColumn")

    @Test
    fun killedAfterAllColumnsBeforeTheCommit() = killedAt("midAll")

    @Test
    fun killedAfterTheCommit() = killedAt("afterCommit")

    @Test
    fun v3DataKilledAfterTheBackup() = killedAt("afterBackup", "v3-data", 3)

    @Test
    fun v3DataKilledAfterTheMarker() = killedAt("afterMarker", "v3-data", 3)

    @Test
    fun v3DataKilledAfterTheFirstNewColumn() = killedAt("midFirstColumn", "v3-data", 3)

    @Test
    fun v3DataKilledAfterAllColumnsBeforeTheCommit() = killedAt("midAll", "v3-data", 3)

    @Test
    fun v3DataKilledAfterTheCommit() = killedAt("afterCommit", "v3-data", 3)

    @Test
    fun theGoldenV4FixtureHoldsTheRowsOfV3AndNothingInTheNewColumns() =
        inTempDir { dir ->
            val v3 = tables(dir.resolve("v3.db").also { Files.write(it, golden(3)) })
            val v4 = tables(dir.resolve("v4.db").also { Files.write(it, golden(4)) })
            assertEquals(v3.keys, v4.keys)
            for ((table, rows) in v3) {
                val new = addedInV4[table].orEmpty()
                assertEquals(rows, v4.getValue(table).map { it - new }, table)
                assertTrue(v4.getValue(table).all { row -> new.all { it in row && row[it] == null } }, table)
            }
        }

    @Test
    fun theGoldenV3FixtureHoldsTheRowsOfV2AndNothingInTheNewColumns() =
        inTempDir { dir ->
            val v2 = tables(dir.resolve("v2.db").also { Files.write(it, golden(2)) })
            val v3 = tables(dir.resolve("v3.db").also { Files.write(it, golden(3)) })
            assertEquals(v2.keys, v3.keys)
            for ((table, rows) in v2) {
                val new = added[table].orEmpty()
                assertEquals(rows, v3.getValue(table).map { it - new }, table)
                assertTrue(v3.getValue(table).all { row -> new.all { it in row && row[it] == null } }, table)
            }
        }

    /**
     * v2 and v3 (what Kyle may have) must match column for column, order included. A v1 file has `occurrence.pushed` last (1.sqm
     * appended it), so there the order is ignored; SQLDelight writes every column name out, and
     * TesterGoldenDatabaseTest reads the migrated v1 file back through the app.
     */
    @Test
    fun aNewInstallHasExactlyTheSchemaOfAMigratedOne() =
        inTempDir { dir ->
            fun schema(
                file: Path,
                ordered: Boolean,
            ): String =
                open(file) { d ->
                    val names = d.strings("SELECT type, name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name", 2)
                    names.joinToString("\n") { (type, name) ->
                        val rows =
                            if (type == "table") {
                                d
                                    .strings("SELECT cid, name, type, \"notnull\", dflt_value, pk FROM pragma_table_info('$name')", 6)
                                    .map { if (ordered) it else it.drop(1) }
                            } else {
                                d.strings("SELECT name FROM pragma_index_info('$name')", 1)
                            }
                        "$type $name " + if (ordered) rows.toString() else rows.map { it.toString() }.sorted().toString()
                    }
                }
            val fresh = dir.resolve("fresh.db")
            JvmDriverFactory(fresh).create().close()
            for (name in listOf("v1", "v2", "v3", "v3-data")) {
                val old = dir.resolve("$name.db").also { Files.write(it, fixture(name)) }
                JvmDriverFactory(old).create().close()
                assertEquals(schema(fresh, name != "v1"), schema(old, name != "v1"), "from $name")
            }
        }
}
