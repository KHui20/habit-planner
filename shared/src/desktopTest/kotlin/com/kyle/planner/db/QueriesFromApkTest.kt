package com.kyle.planner.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-019: the generated queries must match the SQL found in the 0.1.0 APK (docs/spec/queries-from-apk.sql).
 * Runs every generated query once against a real SQLite database and compares the SQL text it sends.
 */
class QueriesFromApkTest {
    /** Built at runtime by SQLDelight (`= ?` vs `IS ?` for a nullable argument); the spec lists only their prefix. */
    private val runtimeBuiltPrefixes =
        setOf(
            "SELECT id, deleted FROM item WHERE parent_id",
            "SELECT schedule.id, schedule.item_id, schedule.rule, schedule.start_date, schedule.end_date, schedule.deleted " +
                "FROM schedule WHERE item_id",
        )

    /** The columns v3 and v4 appended, as SELECT * names them now, and what T-035 added to two WHERE clauses. */
    private val newColumns =
        listOf("external_id", "notes").map { ", project.$it" } +
            listOf("external_id", "done_override", "reminder_minutes_before").map { ", item.$it" } +
            listOf("schedule", "s").flatMap { table ->
                listOf("title", "notes", "default_start_time", "default_minutes", "reminder_minutes_before", "target_minutes")
                    .map { ", $table.$it" }
            } +
            listOf("occurrence", "o").flatMap { table ->
                listOf("title", "notes", "reminder_minutes_before", "target_minutes").map { ", $table.$it" }
            } +
            listOf(" AND o.moved_to IS NOT o.date", " AND moved_to IS NOT date")

    /** In the APK too, but not in the spec extract (UPDATEs and a runtime-built query). */
    private val notInSpec =
        setOf(
            "UPDATE change_log SET applied = 1 WHERE id = ? AND hlc = ? AND entity = ? AND entity_id = ? AND field = ? AND value_json = ?",
            "UPDATE meta SET last_hlc = ? WHERE id = 1",
        )

    @Test
    fun everySpecStatementIsGenerated() {
        val generated = runAllQueries()
        val missing =
            SpecFiles.queryStatements().filterNot { spec ->
                spec in generated || (spec in runtimeBuiltPrefixes && generated.any { it.startsWith("$spec ") })
            }
        assertTrue(missing.isEmpty(), "spec statements not generated:\n" + missing.joinToString("\n"))
    }

    @Test
    fun everyGeneratedStatementIsInTheSpec() {
        val spec = SpecFiles.queryStatements()
        val extra =
            runAllQueries().filterNot { sql ->
                sql in spec || sql in notInSpec || runtimeBuiltPrefixes.any { sql.startsWith("$it ") } || isSelectForOccurrence(sql)
            }
        assertTrue(extra.isEmpty(), "generated statements not in the spec:\n" + extra.joinToString("\n"))
    }

    @Test
    fun specHasThirtySixStatements() {
        assertEquals(36, SpecFiles.queryStatements().size)
    }

    private fun isSelectForOccurrence(sql: String) =
        sql.startsWith("SELECT te.id, te.occurrence_id, te.started_at, te.ended_at, te.manual, te.deleted FROM time_entry te ") &&
            (" WHERE te.occurrence_id = ? " in sql || " WHERE te.occurrence_id IS ? " in sql)

    private fun runAllQueries(): Set<String> {
        val driver = RecordingDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
        PlannerDatabase.Schema.create(driver)
        driver.statements.clear()
        val db = PlannerDatabase(driver)
        runSyncQueries(db)
        runEntityQueries(db)
        // SELECT * now names the appended columns; without them these are the 0.1.0 statements
        return driver.statements.map { sql -> withoutNewColumns(SpecFiles.normalise(sql)) }.toSet()
    }

    private fun withoutNewColumns(sql: String) = newColumns.fold(sql) { text, column -> text.replace(column, "") }

    private fun runSyncQueries(db: PlannerDatabase) {
        with(db.changeLogQueries) {
            insert("c", "d", "h", "item", "i", "title", "\"t\"", true)
            markApplied("c", "h", "item", "i", "title", "\"t\"")
            selectApplied("c", "h", "item", "i", "title", "\"t\"").executeAsList()
            containsId("c").executeAsOne()
            count().executeAsOne()
            selectAll().executeAsList()
            selectForEntity("item", "i").executeAsList()
            selectByDeviceAfter("d", "").executeAsList()
            selectQuarantined().executeAsList()
        }
        db.daySettingQueries.selectBetween("2026-01-01", "2026-01-31").executeAsList()
        with(db.fieldClockQueries) {
            upsert("item", "i", "title", "h", "c", "\"t\"")
            select("item", "i", "title").executeAsList()
            selectAll().executeAsList()
            selectForEntity("item", "i").executeAsList()
        }
        with(db.metaQueries) {
            insertIfAbsent("d")
            updateLastHlc("h")
            upsertCursor("d", 1)
            select().executeAsList()
            selectCursor("d").executeAsList()
        }
    }

    private fun runEntityQueries(db: PlannerDatabase) {
        with(db.itemQueries) {
            selectById("i").executeAsList()
            selectLive().executeAsList()
            selectChildIds("i").executeAsList()
            selectChildIds(null).executeAsList()
        }
        with(db.occurrenceQueries) {
            selectById("i:2026-01-01").executeAsList()
            selectBetween("2026-01-01", "2026-01-31").executeAsList()
            selectForItem("i").executeAsList()
            selectOpen().executeAsList()
            selectDoneItemIds().executeAsList()
        }
        with(db.projectQueries) {
            selectById("p").executeAsList()
            selectLive().executeAsList()
        }
        with(db.scheduleQueries) {
            selectById("s").executeAsList()
            selectLive().executeAsList()
            selectForItem("i").executeAsList()
            selectForItem(null).executeAsList()
        }
        db.settingsQueries.selectById("global").executeAsList()
        with(db.timeEntryQueries) {
            selectById("t").executeAsList()
            selectLiveById("t").executeAsList()
            selectLive().executeAsList()
            selectForOccurrence("i:2026-01-01").executeAsList()
            selectForOccurrence(null).executeAsList()
            selectRunning().executeAsList()
            selectRunningRaw().executeAsList()
        }
    }
}
