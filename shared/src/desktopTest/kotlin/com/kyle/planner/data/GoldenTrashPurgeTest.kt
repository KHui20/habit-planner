package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.planning.Planning
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** 2026-12-24T10:00Z, the golden databases' "now". */
private const val NOW = 1_798_106_400_000L
private const val DAY_MS = 86_400_000L
private val TABLES = listOf("item", "project", "occurrence", "schedule", "time_entry", "change_log", "field_clock")

/**
 * T-022: the purge run over every golden database (a copy of each, migrated as the app would), showing which rows go.
 * The golden data knows a second device (a peer cursor and a change from it), which a real phone does not.
 */
class GoldenTrashPurgeTest {
    private val versions = 1..PlannerDatabase.Schema.version

    private class Golden(
        version: Long,
    ) {
        val clock = TestClock(NOW)
        val driver: SqlDriver =
            Files.createTempDirectory("golden-purge").resolve("planner.db").let { file ->
                Files.write(file, requireNotNull(javaClass.classLoader.getResource("golden/v$version/planner.db")).readBytes())
                JvmDriverFactory(file).create()
            }
        private var ids = 0
        val planner = Planner(driver, clock, { TimeZone.UTC }, ids = { "purge-${++ids}" }, context = EmptyCoroutineContext)

        fun forgetTheOtherDevice() {
            driver.execute(null, "DELETE FROM peer_cursor", 0)
            driver.execute(null, "DELETE FROM change_log WHERE device_id <> 'golden-device'", 0)
        }

        /** Every row of [table], as one string per row. */
        fun rows(table: String): Set<String> =
            driver
                .executeQuery(null, "SELECT * FROM $table", { cursor ->
                    val rows = mutableSetOf<String>()
                    while (cursor.next().value) {
                        rows +=
                            generateSequence(0) { it + 1 }
                                .map { i -> runCatching { cursor.getString(i) ?: "-" }.getOrNull() }
                                .takeWhile { it != null }
                                .joinToString("|")
                    }
                    QueryResult.Value(rows.toSet())
                }, 0)
                .value

        fun all() = TABLES.associateWith(::rows)

        fun minutes() =
            runBlocking {
                Planning(planner).stats.summary(LocalDate(2026, 12, 1), LocalDate(2026, 12, 31)).let {
                    Triple(it.minutes, it.minutesByDay, it.minutesByItem)
                }
            }
    }

    @Test
    fun aKnownSecondDeviceMeansNothingIsErased() =
        runBlocking {
            for (version in versions) {
                val golden = Golden(version)
                golden.clock.nowMs += 31 * DAY_MS
                val before = golden.all()

                assertEquals(PurgeResult(), golden.planner.trash.purge(), "v$version")
                assertEquals(before, golden.all(), "v$version")
                golden.driver.close()
            }
        }

    @Test
    fun onOneDeviceOnlyTheBinnedTaskGoesAfterThirtyDays() =
        runBlocking {
            for (version in versions) {
                val golden = Golden(version).apply { forgetTheOtherDevice() }
                golden.clock.nowMs += 29 * DAY_MS
                assertEquals(PurgeResult(), golden.planner.trash.purge(), "v$version")

                golden.clock.nowMs = NOW + 30 * DAY_MS
                val before = golden.all()
                val minutes = golden.minutes()

                val erased = golden.planner.trash.purge()

                // "binned" is the only deleted item; the removed line of "loose" and the deleted log entry are not the trash
                assertEquals(PurgeResult(items = setOf("binned")), erased, "v$version")
                val after = golden.all()
                for ((table, rows) in before) {
                    val gone = rows - after.getValue(table)
                    assertEquals(gone.filter { "binned" in it }.toSet(), gone, "v$version: $table lost another row")
                    assertEquals(rows - gone, after.getValue(table), "v$version: $table gained a row")
                }
                assertEquals(minutes, golden.minutes(), "v$version")
                golden.driver.close()
            }
        }

    @Test
    fun aDeletedProjectGoesButWhatHasLoggedTimeKeepsItsName() =
        runBlocking {
            for (version in versions) {
                val golden = Golden(version).apply { forgetTheOtherDevice() }
                val planner = golden.planner
                // the golden timer on "read" still runs: stop it, so that the totals stand still
                planner.timeEntries.stop("g-0367", golden.clock.now())
                // time on the bottom of the tree "move" > "boxes" > "tape"
                Planning(planner).timeLog.logTime("tape", LocalDate(2026, 12, 24), 5)
                val minutes = golden.minutes()
                planner.projects.delete("home")
                planner.items.delete("report")
                planner.items.delete("stretch")
                golden.clock.nowMs += 30 * DAY_MS
                val entries = golden.rows("time_entry")

                val erased = planner.trash.purge()

                assertEquals(setOf("binned", "report"), erased.items, "v$version")
                assertEquals(setOf("move", "boxes", "tape", "stretch"), erased.stubbedItems, "v$version")
                assertEquals(emptySet(), erased.projects, "v$version")
                assertEquals(setOf("home"), erased.stubbedProjects, "v$version")
                val titles = planner.items.observeTitles().first()
                assertEquals("Pack boxes", titles["boxes"], "v$version")
                assertEquals("Buy tape", titles["tape"], "v$version")
                assertEquals(PurgeResult(), planner.trash.purge(), "v$version: again")
                assertEquals(setOf("s-stretch"), erased.schedules, "v$version")
                assertEquals(entries, golden.rows("time_entry"), "v$version")
                assertEquals(minutes, golden.minutes(), "v$version")
                assertNotNull(planner.projects.get("work"))
                golden.driver.close()
            }
        }
}
