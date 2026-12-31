@file:Suppress("MaxLineLength", "NestedBlockDepth", "LargeClass", "LongMethod", "FunctionNaming")

package com.kyle.planner.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.kyle.planner.data.JvmDriverFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tester (T-019), independent of the Developer's SchemaFromApkTest / MigrationTest: parses
 * docs/spec/schema-v2-from-apk.sql itself, builds a reference database from it, and compares it with the
 * database SQLDelight creates (sqlite_master text and PRAGMA structure). Then builds a populated v1 database,
 * migrates it through the desktop driver factory (D24) and compares every row, does the same for populated v2 and
 * v3 databases, and opens a populated v4 one proving no row and no byte of data changes.
 */
class TesterSchemaMigrationTest {
    private val specDir = File(requireNotNull(System.getProperty("planner.specDir")))

    // ---------- spec parsing (own implementation) ----------
    private fun specStatements(): List<String> {
        val text = File(specDir, "schema-v2-from-apk.sql").readText()
        val noHeader = text.lines().filterNot { it.startsWith("--") }.joinToString("\n")
        return noHeader.split(Regex("\n[ \t]*\n")).map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun stripComments(sql: String) = sql.lines().joinToString("\n") { it.substringBefore("--") }

    private fun norm(sql: String) =
        stripComments(sql)
            .replace(Regex("\\s+"), " ")
            .trim()
            .removeSuffix(";")
            .trim()

    // the spec lists indexes before tables (alphabetical); tables must be created first
    private val createStatements get() =
        specStatements()
            .filter {
                it.startsWith("CREATE")
            }.sortedBy { if (it.startsWith("CREATE TABLE")) 0 else 1 }
    private val migrationStatements get() = specStatements().filter { it.startsWith("ALTER") }

    // schema v3 (T-017; white paper "Project import", D49): four nullable columns appended, nothing else
    private val v3Columns =
        mapOf(
            "project" to listOf("external_id TEXT", "notes TEXT"),
            "item" to listOf("external_id TEXT", "done_override INTEGER", "reminder_minutes_before INTEGER"),
        )
    private val v3Alters =
        v3Columns.flatMap { (table, added) -> added.map { "ALTER TABLE $table ADD COLUMN $it" } }

    /** The spec's v2 CREATE statements with the v3 columns appended (normalised text). */
    private val v3CreateStatements get() =
        createStatements.map(::norm).map { statement ->
            val added = v3Columns.entries.firstOrNull { statement.startsWith("CREATE TABLE ${it.key} ") }?.value
            if (added == null) {
                statement
            } else {
                assertTrue(statement.endsWith(" )"), statement)
                statement.removeSuffix(" )") + ", " + added.joinToString(", ") + " )"
            }
        }

    // schema v4 (T-036, D70): ten nullable columns appended, nothing else
    private val v4Columns =
        mapOf(
            "schedule" to
                listOf(
                    "title TEXT",
                    "notes TEXT",
                    "default_start_time TEXT",
                    "default_minutes INTEGER",
                    "reminder_minutes_before INTEGER",
                    "target_minutes INTEGER",
                ),
            "occurrence" to listOf("title TEXT", "notes TEXT", "reminder_minutes_before INTEGER", "target_minutes INTEGER"),
        )
    private val v4Alters =
        v4Columns.flatMap { (table, added) -> added.map { "ALTER TABLE $table ADD COLUMN $it" } }

    /** The v3 CREATE statements with the v4 columns appended. */
    private val v4CreateStatements get() =
        v3CreateStatements.map { statement ->
            val added = v4Columns.entries.firstOrNull { statement.startsWith("CREATE TABLE ${it.key} ") }?.value
            if (added == null) statement else statement.removeSuffix(" )") + ", " + added.joinToString(", ") + " )"
        }

    private fun execAll(
        driver: SqlDriver,
        sql: List<String>,
    ) = sql.forEach { driver.execute(null, it, 0) }

    private fun query(
        driver: SqlDriver,
        sql: String,
        cols: Int = 1,
    ): List<List<String?>> =
        driver
            .executeQuery(null, sql, { c ->
                val rows = mutableListOf<List<String?>>()
                while (c.next().value) rows += (0 until cols).map { c.getString(it) }
                QueryResult.Value(rows)
            }, 0)
            .value

    private fun tableNames(d: SqlDriver) =
        query(d, "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name").map {
            it[0]!!
        }

    private fun columns(
        d: SqlDriver,
        table: String,
    ): List<String> =
        d
            .executeQuery(null, "PRAGMA table_info($table)", { c ->
                val out = mutableListOf<String>()
                while (c.next().value) out += (0..5).joinToString("|") { c.getString(it) ?: "NULL" }
                QueryResult.Value(out)
            }, 0)
            .value

    private fun newDriver() = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)

    @Test
    fun specHasElevenTablesAndEightIndexes() {
        assertEquals(11, createStatements.count { it.startsWith("CREATE TABLE") })
        assertEquals(8, createStatements.count { it.startsWith("CREATE INDEX") })
        assertEquals(1, migrationStatements.size)
    }

    @Test
    fun generatedDatabaseEqualsReferenceBuiltFromTheSpecFile() {
        val reference = newDriver()
        execAll(reference, v4CreateStatements)
        val generated = newDriver()
        PlannerDatabase.Schema.create(generated)

        // 1. normalised-whitespace text of every stored CREATE statement
        val refSql = query(reference, "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL").map { norm(it[0]!!) }.sorted()
        val genSql = query(generated, "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL").map { norm(it[0]!!) }.sorted()
        assertEquals(refSql.joinToString("\n"), genSql.joinToString("\n"))
        assertEquals(19, genSql.size)

        // 2. the raw spec statements, normalised, equal the generated ones (independent of sqlite_master quirks)
        assertEquals(v4CreateStatements.sorted(), genSql)

        // 3. structure: tables, columns in order with type / not-null / default / pk, indexes
        assertEquals(tableNames(reference), tableNames(generated))
        assertEquals(11, tableNames(generated).size)
        for (t in tableNames(generated)) assertEquals(columns(reference, t), columns(generated, t), "columns of $t")
        assertEquals(
            query(reference, "SELECT name, tbl_name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%' ORDER BY name", 2),
            query(generated, "SELECT name, tbl_name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%' ORDER BY name", 2),
        )
    }

    @Test
    fun schemaVersionIsFourAndEveryStepOnlyAddsItsColumns() {
        assertEquals(4L, PlannerDatabase.Schema.version)
        val d = newDriver()
        execAll(d, v1Statements())
        val seen = mutableListOf<String>()
        val recording =
            object : SqlDriver by d {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?,
                ): QueryResult<Long> {
                    seen += sql
                    return d.execute(identifier, sql, parameters, binders)
                }
            }
        PlannerDatabase.Schema.migrate(recording, 1, 2)
        assertEquals(migrationStatements.map(::norm), seen.map(::norm))
        // 2 -> 3 is exactly the four additive columns
        seen.clear()
        PlannerDatabase.Schema.migrate(recording, 2, 3)
        assertEquals(v3Alters.sorted(), seen.map(::norm).sorted())
        // 3 -> 4 is exactly the ten additive columns
        seen.clear()
        PlannerDatabase.Schema.migrate(recording, 3, 4)
        assertEquals(v4Alters.sorted(), seen.map(::norm).sorted())
        assertEquals(10, seen.size)
        // after migration the v1 database has the same set of columns as a fresh v4 one
        val fresh = newDriver()
        PlannerDatabase.Schema.create(fresh)
        for (t in tableNames(fresh)) {
            assertEquals(
                columns(fresh, t).map { it.substringAfter('|') }.sorted(),
                columns(d, t).map { it.substringAfter('|') }.sorted(),
                "migrated columns of $t",
            )
        }
    }

    // v1 = the v2 spec with the single `pushed` column removed (the only v1 -> v2 difference, per the spec header)
    private fun v1Statements(): List<String> =
        createStatements.map { s ->
            if (s.startsWith("CREATE TABLE occurrence")) {
                s.lines().filterNot { it.contains("pushed TEXT") || it.trim().startsWith("--") }.joinToString("\n")
            } else {
                s
            }
        }

    private fun populate(
        d: SqlDriver,
        withPushed: Boolean,
    ) {
        val sql =
            mutableListOf(
                "INSERT INTO meta(id, device_id, last_hlc) VALUES (1, 'dev-1', '001798106400000-00007-dev-1')",
                "INSERT INTO settings(id, day_start, cascade_default, time_zone) VALUES ('settings', '02:00', 0, 'Europe/Berlin')",
                "INSERT INTO project(id, name, color, archived, sort_key, deleted) VALUES ('p1', 'Research', 16724736, 0, 'V', 0)",
                "INSERT INTO project(id, name, color, archived, sort_key, deleted) VALUES ('p2', 'Old', 1, 1, 'a', 1)",
                "INSERT INTO item(id, kind, title, notes, project_id, parent_id, priority, due_date, default_start_time, default_minutes, target_minutes, sort_key, archived, deleted) VALUES ('i1', 'TASK', 'Draft manuscript', 'n', 'p1', NULL, 3, '2026-12-31', '09:00', 60, NULL, 'V', 0, 0)",
                "INSERT INTO item(id, kind, title, notes, project_id, parent_id, priority, due_date, default_start_time, default_minutes, target_minutes, sort_key, archived, deleted) VALUES ('i2', 'TASK', 'Methods, with comma', '', 'p1', 'i1', 0, NULL, NULL, NULL, NULL, 'a', 0, 0)",
                "INSERT INTO item(id, kind, title, notes, project_id, parent_id, priority, due_date, default_start_time, default_minutes, target_minutes, sort_key, archived, deleted) VALUES ('h1', 'HABIT', 'Stretch', '', NULL, NULL, 1, NULL, '07:00', 5, 5, 'b', 0, 0)",
                "INSERT INTO item(id, kind, title, notes, project_id, parent_id, priority, due_date, default_start_time, default_minutes, target_minutes, sort_key, archived, deleted) VALUES ('x1', 'TASK', 'Deleted one', '', NULL, NULL, 0, NULL, NULL, NULL, NULL, 'c', 1, 1)",
                "INSERT INTO schedule(id, item_id, rule, start_date, end_date, deleted) VALUES ('s1', 'h1', '{\"type\":\"weekdays\",\"days\":[1,3,5]}', '2026-12-01', NULL, 0)",
                "INSERT INTO schedule(id, item_id, rule, start_date, end_date, deleted) VALUES ('s2', 'h1', '{\"type\":\"timesPerWeek\",\"n\":3}', '2026-11-01', '2026-11-30', 0)",
                "INSERT INTO day_setting(id, cascade_times) VALUES ('2026-12-20', 0)",
                "INSERT INTO time_entry(id, occurrence_id, started_at, ended_at, manual, deleted) VALUES ('t1', 'h1:2026-12-20', 1798106400000, 1798106700000, 0, 0)",
                "INSERT INTO time_entry(id, occurrence_id, started_at, ended_at, manual, deleted) VALUES ('t2', 'i1:2026-12-20', 1798110000000, NULL, 0, 0)",
                "INSERT INTO time_entry(id, occurrence_id, started_at, ended_at, manual, deleted) VALUES ('t3', 'i2:2026-12-20', 1798106400000, 1798107000000, 1, 1)",
                "INSERT INTO change_log(id, device_id, hlc, entity, entity_id, field, value_json, applied) VALUES ('c1', 'dev-1', '001798106400000-00001-dev-1', 'item', 'i1', 'title', '\"Draft manuscript\"', 1)",
                "INSERT INTO field_clock(entity, entity_id, field, hlc, change_id, value_json) VALUES ('item', 'i1', 'title', '001798106400000-00001-dev-1', 'c1', '\"Draft manuscript\"')",
                "INSERT INTO peer_cursor(device_id, seq) VALUES ('dev-2', 41)",
            )
        val cols = "id, item_id, date, status, moved_to, planned_start, planned_minutes, start_day_offset, sort_key, completed_at, deleted"
        val vals = {
            id: String,
            item: String,
            date: String,
            status: String,
            moved: String,
            start: String,
            min: String,
            off: Int,
            sk: String,
            done: String,
            del: Int,
            ->
            "'$id', '$item', '$date', '$status', $moved, $start, $min, $off, '$sk', $done, $del"
        }
        val rows =
            listOf(
                vals("i1:2026-12-20", "i1", "2026-12-20", "DONE", "NULL", "'09:00'", "60", 0, "a", "1798110000000", 0),
                vals("i2:2026-12-20", "i2", "2026-12-20", "OPEN", "NULL", "'23:30'", "90", 1, "b", "NULL", 0),
                vals("h1:2026-12-20", "h1", "2026-12-20", "MOVED", "'2026-12-21'", "'07:00'", "5", 0, "c", "NULL", 0),
                vals("h1:2026-12-21", "h1", "2026-12-21", "SKIPPED", "NULL", "NULL", "NULL", 0, "", "NULL", 0),
                vals("x1:2026-12-22", "x1", "2026-12-22", "OPEN", "NULL", "NULL", "NULL", 0, "", "NULL", 1),
            )
        rows.forEachIndexed { n, v ->
            sql +=
                if (withPushed) {
                    val pushed =
                        if (n ==
                            2
                        ) {
                            "'[{\"item\":\"i2\",\"from\":\"10:00\",\"fromDay\":0,\"to\":\"11:00\",\"toDay\":0,\"minutes\":30}]'"
                        } else {
                            "'[]'"
                        }
                    "INSERT INTO occurrence($cols, pushed) VALUES ($v, $pushed)"
                } else {
                    "INSERT INTO occurrence($cols) VALUES ($v)"
                }
        }
        execAll(d, sql)
    }

    private fun columnNames(d: SqlDriver): Map<String, List<String>> =
        tableNames(d).associateWith { t -> columns(d, t).map { it.split('|')[1] }.sorted() }

    /** Every row of every table, read through [only] (the columns of an earlier schema) or all columns. */
    private fun dump(
        d: SqlDriver,
        only: Map<String, List<String>> = columnNames(d),
    ): Map<String, List<List<String?>>> =
        tableNames(d).associateWith { t ->
            val cols = only.getValue(t)
            query(d, "SELECT ${cols.joinToString()} FROM $t ORDER BY ${cols.joinToString()}", cols.size)
        }

    /** The columns added since [columnsByTable] exist and are NULL on every row that was there before. */
    private fun assertColumnsAreNull(
        d: SqlDriver,
        columnsByTable: Map<String, List<String>> = v3Columns + v4Columns,
    ) {
        for ((table, added) in columnsByTable) {
            val count = query(d, "SELECT count(*) FROM $table")[0][0]!!.toInt()
            assertTrue(count > 0, "$table is populated")
            for (column in added.map { it.substringBefore(' ') }) {
                assertEquals("0", query(d, "SELECT count(*) FROM $table WHERE $column IS NOT NULL")[0][0], "$table.$column")
            }
        }
    }

    private fun sha(f: Path) = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f)).joinToString("") { "%02x".format(it) }

    private fun fileDb(
        dir: Path,
        statements: List<String>,
        version: Int,
        withPushed: Boolean,
    ): Path {
        val f = dir.resolve("planner.db")
        val d = JdbcSqliteDriver("jdbc:sqlite:$f")
        execAll(d, statements)
        populate(d, withPushed)
        d.execute(null, "PRAGMA user_version = $version", 0)
        d.close()
        return f
    }

    @Test
    fun v1DatabaseMigratesToV4KeepsEveryRowAndIsBackedUp() {
        val dir = Files.createTempDirectory("tester-v1-")
        try {
            val file = fileDb(dir, v1Statements(), 1, withPushed = false)
            val (oldColumns, before) =
                JdbcSqliteDriver("jdbc:sqlite:$file").let { d -> (columnNames(d) to dump(d)).also { d.close() } }
            val shaBefore = sha(file)
            assertEquals(5, before.getValue("occurrence").size)

            val driver = JvmDriverFactory(file).create()
            try {
                // `pushed` did not exist in v1; every other table is read through its v1 columns
                val after = dump(driver, oldColumns + ("occurrence" to columnNames(driver).getValue("occurrence")))
                assertEquals(before.keys, after.keys)
                assertColumnsAreNull(driver)
                for ((t, rows) in before) {
                    if (t != "occurrence") {
                        assertEquals(rows, after.getValue(t), "table $t changed by the migration")
                    }
                }
                // occurrence: all v1 columns equal, new column pushed = '[]' on every pre-existing row
                val cols = columns(driver, "occurrence").map { it.split('|')[1] }
                assertTrue("pushed" in cols)
                val newer = v4Columns.getValue("occurrence").map { it.substringBefore(' ') }.toSet()
                val v1cols = cols.filter { it != "pushed" && it !in newer }.sorted()
                assertEquals(11, v1cols.size, "every v1 column of occurrence is compared: $v1cols")
                val occAfter =
                    query(driver, "SELECT ${v1cols.joinToString()} FROM occurrence ORDER BY ${v1cols.joinToString()}", v1cols.size)
                assertEquals(before.getValue("occurrence"), occAfter)
                assertEquals(List(5) { "[]" }, query(driver, "SELECT pushed FROM occurrence").map { it[0] })
                assertEquals("4", query(driver, "PRAGMA user_version")[0][0])
            } finally {
                driver.close()
            }
            val backup = dir.resolve("planner.db.bak-v1")
            assertTrue(Files.exists(backup), "backup .bak-v1 must exist")
            assertEquals(shaBefore, sha(backup), "backup must be the untouched v1 file")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun v2DatabaseMigratesToV4KeepsEveryRowAndIsBackedUp() {
        val dir = Files.createTempDirectory("tester-v2-")
        try {
            val file = fileDb(dir, createStatements, 2, withPushed = true)
            val (oldColumns, before) =
                JdbcSqliteDriver("jdbc:sqlite:$file").let { d -> (columnNames(d) to dump(d)).also { d.close() } }
            val shaBefore = sha(file)
            assertTrue(
                before.getValue("occurrence").any { row ->
                    row.any { it?.startsWith("[{\"item\":\"i2\"") == true }
                },
                "fixture holds a non-empty pushed JSON",
            )

            val driver = JvmDriverFactory(file).create()
            try {
                assertEquals(before, dump(driver, oldColumns), "migrating a v2 database must not alter any row")
                assertColumnsAreNull(driver)
                assertEquals("4", query(driver, "PRAGMA user_version")[0][0])
            } finally {
                driver.close()
            }
            assertFalse(Files.exists(dir.resolve("planner.db.bak-v1")))
            val backup = dir.resolve("planner.db.bak-v2")
            assertTrue(Files.exists(backup), "backup .bak-v2 must exist")
            assertEquals(shaBefore, sha(backup), "backup must be the untouched v2 file")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    /** Something in every column v3 added, as Kyle's database may have. */
    private fun fillV3Columns(file: Path) {
        val d = JdbcSqliteDriver("jdbc:sqlite:$file")
        execAll(
            d,
            listOf(
                "UPDATE project SET external_id = 'P1', notes = 'project notes' WHERE id = 'p1'",
                "UPDATE item SET external_id = 'T1', done_override = 1, reminder_minutes_before = 10 WHERE id = 'i1'",
                "UPDATE item SET done_override = 0, reminder_minutes_before = 0 WHERE id = 'h1'",
            ),
        )
        d.close()
    }

    @Test
    fun v3DatabaseMigratesToV4KeepsEveryRowAndIsBackedUp() {
        val dir = Files.createTempDirectory("tester-v3-")
        try {
            val file = fileDb(dir, v3CreateStatements, 3, withPushed = true)
            fillV3Columns(file)
            val (oldColumns, before) =
                JdbcSqliteDriver("jdbc:sqlite:$file").let { d -> (columnNames(d) to dump(d)).also { d.close() } }
            val shaBefore = sha(file)
            assertTrue(
                before.getValue("occurrence").any { row ->
                    row.any { it?.startsWith("[{\"item\":\"i2\"") == true }
                },
                "fixture holds a non-empty pushed JSON",
            )
            assertTrue(before.getValue("item").any { "T1" in it && "10" in it }, "fixture holds v3 values")

            val driver = JvmDriverFactory(file).create()
            try {
                assertEquals(before, dump(driver, oldColumns), "migrating a v3 database must not alter any row")
                assertColumnsAreNull(driver, v4Columns)
                assertEquals("4", query(driver, "PRAGMA user_version")[0][0])
            } finally {
                driver.close()
            }
            assertFalse(Files.exists(dir.resolve("planner.db.bak-v1")))
            assertFalse(Files.exists(dir.resolve("planner.db.bak-v2")))
            val backup = dir.resolve("planner.db.bak-v3")
            assertTrue(Files.exists(backup), "backup .bak-v3 must exist")
            assertEquals(shaBefore, sha(backup), "backup must be the untouched v3 file")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun v4DatabaseOpensWithoutChangingAnyRowOrMakingABackup() {
        val dir = Files.createTempDirectory("tester-v4-")
        try {
            val file = fileDb(dir, v4CreateStatements, 4, withPushed = true)
            val before = JdbcSqliteDriver("jdbc:sqlite:$file").let { d -> dump(d).also { d.close() } }
            val shaBefore = sha(file)

            val driver = JvmDriverFactory(file).create()
            try {
                assertEquals(before, dump(driver), "opening a v4 database must not alter any row")
            } finally {
                driver.close()
            }
            for (version in 1..4) assertFalse(Files.exists(dir.resolve("planner.db.bak-v$version")), "bak-v$version")
            assertEquals(shaBefore, sha(file), "opening a same-version database must not rewrite the file")
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun newDatabaseGetsSchemaV4AndNoBackup() {
        val dir = Files.createTempDirectory("tester-new-")
        try {
            val file = dir.resolve("planner.db")
            val d = JvmDriverFactory(file).create()
            try {
                assertEquals(11, tableNames(d).size)
                assertEquals("4", query(d, "PRAGMA user_version")[0][0])
            } finally {
                d.close()
            }
            assertEquals(
                listOf("planner.db"),
                dir
                    .toFile()
                    .list()!!
                    .filter { !it.endsWith("-journal") }
                    .sorted(),
            )
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
