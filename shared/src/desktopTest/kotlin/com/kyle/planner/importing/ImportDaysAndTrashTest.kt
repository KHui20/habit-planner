package com.kyle.planner.importing

import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.Planning
import com.kyle.planner.ui.model.Messages
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 2026-12-24, the day of [TestPlanner.START_MS]. */
private val TODAY = LocalDate(2026, 12, 24)
private val MONDAY = LocalDate(2026, 12, 21)
private val TUESDAY = LocalDate(2026, 12, 22)
private val YESTERDAY = LocalDate(2026, 12, 23)
private val TOMORROW = LocalDate(2026, 12, 25)

/** What no import may change. */
private val UNTOUCHABLE = listOf("schedule", "time_entry", "day_setting", "settings")
private val COMPLETION = setOf("status", "completed_at")

private const val DONE = """"done":true"""

/** D47 (the file's done state ticks and unticks days) and D48 (rows in the trash are restored). */
class ImportDaysAndTrashTest {
    private val t = TestPlanner("a")
    private val planner get() = t.planner
    private val planning = Planning(planner)

    private suspend fun apply(f: ImportFile) = planning.importer.apply(f)

    private suspend fun items() =
        planner.items
            .observeAll()
            .first()
            .associateBy { it.externalId ?: it.id }

    private suspend fun id(key: String) = items().getValue(key).id

    private suspend fun projectKeys() =
        planner.projects
            .observeAll()
            .first()
            .map { it.externalId }

    /** Occurrence rows as column -> value, by occurrence id. */
    private fun lines(): Map<String, Map<String, String?>> {
        val columns =
            listOf(
                "id",
                "item_id",
                "date",
                "status",
                "moved_to",
                "planned_start",
                "planned_minutes",
                "start_day_offset",
                "sort_key",
                "completed_at",
                "pushed",
                "deleted",
            )
        // TestPlanner.rows orders the values by its own column order, which is the table's
        return t.rows("occurrence").map { columns.zip(it).toMap() }.associateBy { it.getValue("id")!! }
    }

    private suspend fun status(
        key: String,
        date: LocalDate,
    ) = planner.occurrences
        .observeForItem(id(key))
        .first()
        .single { it.date == date }
        .status

    private fun days(done: Boolean) =
        importFile(
            projectJson(
                "P",
                "P",
                taskJson("once", "Once", if (done) DONE else ""),
                taskJson("weekly", "Weekly", if (done) DONE else ""),
                taskJson("bare", "No days", if (done) DONE else ""),
            ),
        )

    /** "once": Monday moved to Tuesday, Wednesday skipped, today and tomorrow open; "weekly" repeats. */
    private suspend fun scheduleDays() {
        apply(days(done = false))
        val once = id("once")
        planning.backlog.addToDay(once, MONDAY, LocalTime(9, 0), 30)
        planning.days.moveToDate(once, MONDAY, TUESDAY)
        planning.backlog.addToDay(once, YESTERDAY)
        planning.days.setStatus(once, YESTERDAY, OccurrenceStatus.SKIPPED)
        planning.backlog.addToDay(once, TODAY, LocalTime(10, 0), 45)
        planning.backlog.addToDay(once, TOMORROW)
        planning.timeLog.logTime(once, TUESDAY, 20)
        planning.days.startTimer(once, TODAY)
        planner.schedules.create(Schedule("s", id("weekly"), Recurrence.Daily, YESTERDAY))
        planning.days.setStatus(id("weekly"), YESTERDAY, OccurrenceStatus.DONE)
        planning.backlog.addToDay(id("weekly"), MONDAY)
        t.clock.nowMs += 60_000
    }

    @Test
    fun aTaskTheFileMarksDoneHasItsOpenDaysTickedAndNothingElseChanged() =
        runBlocking {
            scheduleDays()
            val before = lines()
            val untouchable = UNTOUCHABLE.associateWith { t.rows(it) }
            val changes = planner.changes.all().size

            val preview = planning.importer.preview(days(done = true))
            // the repeating task already has a done day, so the app counts it as done: it does not differ
            assertEquals(ImportSummary(tasksUpdated = 2, unchanged = 2, markedDone = 2, dayTicks = 3), preview)
            assertEquals(preview, apply(days(done = true)))

            val once = id("once")
            val after = lines()
            assertEquals(before.keys, after.keys)
            val ticked = setOf("$once:$TUESDAY", "$once:$TODAY", "$once:$TOMORROW")
            for ((key, row) in before) {
                val now = after.getValue(key)
                if (key in ticked) {
                    assertEquals("DONE", now["status"])
                    assertEquals(t.clock.nowMs.toString(), now["completed_at"])
                    assertEquals(row - COMPLETION, now - COMPLETION, key)
                } else {
                    assertEquals(row, now, key)
                }
            }
            assertEquals("MOVED", after.getValue("$once:$MONDAY")["status"])
            assertEquals("SKIPPED", after.getValue("$once:$YESTERDAY")["status"])
            assertEquals(untouchable, UNTOUCHABLE.associateWith { t.rows(it) })
            val written = planner.changes.all().drop(changes)
            assertTrue(written.filter { it.key.entity == "occurrence" }.all { it.key.field in setOf("status", "completedAt") })
            // the days say it for "once"; the task without days needs the override
            assertNull(items().getValue("once").doneOverride)
            assertEquals(true, items().getValue("bare").doneOverride)
            val today = planning.stats.summary(TODAY, TODAY)
            assertEquals(1, today.completion.done)
        }

    @Test
    fun aTaskTheFileReopensHasItsDoneDaysUntickedAndTheSecondImportChangesNothing() =
        runBlocking {
            scheduleDays()
            apply(days(done = true))
            val rows = UNTOUCHABLE.plus(listOf("occurrence", "item", "change_log")).associateWith { t.rows(it) }
            assertTrue(apply(days(done = true)).changesNothing)
            assertEquals(rows, rows.mapValues { t.rows(it.key) })

            val summary = apply(days(done = false))

            assertEquals(ImportSummary(tasksUpdated = 3, unchanged = 1, reopened = 3, dayUnticks = 3), summary)
            assertEquals(OccurrenceStatus.OPEN, status("once", TODAY))
            assertEquals(OccurrenceStatus.OPEN, status("once", TUESDAY))
            assertEquals(OccurrenceStatus.MOVED, status("once", MONDAY))
            assertNull(lines().getValue("${id("once")}:$TODAY")["completed_at"])
            // a repeating task's days stay; the item says what the file says
            assertEquals(OccurrenceStatus.DONE, status("weekly", YESTERDAY))
            assertEquals(false, items().getValue("weekly").doneOverride)
            UNTOUCHABLE.forEach { assertEquals(rows.getValue(it), t.rows(it), it) }
            val again = t.rows("change_log")
            assertTrue(apply(days(done = false)).changesNothing)
            assertEquals(again, t.rows("change_log"))
        }

    @Test
    fun aHabitMadeFromAnImportedTaskKeepsItsDays() =
        runBlocking {
            apply(importFile(projectJson("P", "P", taskJson("h", "H"))))
            planner.items.update(id("h")) { it.copy(kind = ItemKind.HABIT) }
            planning.days.setStatus(id("h"), TODAY, OccurrenceStatus.DONE)
            val before = lines()
            assertTrue(apply(importFile(projectJson("P", "P", taskJson("h", "H")))).changesNothing)
            assertTrue(apply(importFile(projectJson("P", "P", taskJson("h", "H", DONE)))).changesNothing)
            assertEquals(before, lines())
        }

    private val tree =
        importFile(
            projectJson("P", "Research", taskJson("A", "Alpha"), taskJson("B", "Beta", "", taskJson("B1", "Beta one"))),
            projectJson("Q", "Home", taskJson("C", "Gamma")),
        )

    @Test
    fun aTrashedProjectIsRestoredWithTheFileRowsAndTheRestStaysDeletedButKeepsItsTime() =
        runBlocking {
            apply(tree)
            val project =
                planner.projects
                    .observeAll()
                    .first()
                    .first()
                    .id
            planner.items.create(Item("own", ItemKind.TASK, "Own", projectId = project, sortKey = "z"))
            planner.items.create(Item("habit", ItemKind.HABIT, "Habit", projectId = project, sortKey = "zz"))
            planning.backlog.addToDay(id("A"), TODAY)
            planning.timeLog.logTime(id("A"), TODAY, 10)
            planning.timeLog.logTime("own", TODAY, 25)
            planning.timeLog.logTime("habit", TODAY, 5)
            t.clock.nowMs += 60_000
            planner.projects.delete(project)
            t.clock.nowMs += 60_000
            assertEquals(40, planning.stats.summary(TODAY, TODAY).minutes)

            val preview = planning.importer.preview(tree)
            assertEquals(ImportSummary(unchanged = 2, projectsRestored = 1, tasksRestored = 3), preview)
            assertEquals(false, preview.changesNothing)
            assertTrue(
                Messages.importPreview(preview).any {
                    it.startsWith("In the trash here, will be restored and updated: 1 project, 3 tasks")
                },
            )
            assertEquals(preview, apply(tree))

            assertEquals(listOf("P", "Q"), projectKeys())
            assertEquals(setOf("A", "B", "B1", "C"), items().keys, "the task and habit of the app stay in the trash")
            // its day line is back with it, and no logged time is lost or counted twice
            assertEquals(OccurrenceStatus.OPEN, status("A", TODAY))
            val stats = planning.stats.summary(TODAY, TODAY)
            assertEquals(40, stats.minutes)
            assertEquals(10L, stats.minutesByItem[id("A")])
            val rows = t.rows("change_log")
            assertTrue(apply(tree).changesNothing)
            assertEquals(rows, t.rows("change_log"))

            // deleted again, the restored ones go with the project, and what stayed behind still counts
            planner.projects.delete(project)
            assertEquals(40, planning.stats.summary(TODAY, TODAY).minutes)
        }

    @Test
    fun aTaskThatWasAlreadyInTheTrashBeforeItsProjectStillHasItsTimeAfterARestore() =
        runBlocking {
            apply(tree)
            planning.timeLog.logTime(id("A"), TODAY, 10)
            planning.timeLog.logTime(id("B"), TODAY, 7)
            val project =
                planner.projects
                    .observeAll()
                    .first()
                    .first()
                    .id
            val alpha = id("A")
            t.clock.nowMs += 60_000
            planner.items.delete(alpha)
            t.clock.nowMs += 60_000
            planner.projects.delete(project)
            t.clock.nowMs += 60_000
            apply(importFile(projectJson("P", "Research", taskJson("B", "Beta"))))
            val stats = planning.stats.summary(TODAY, TODAY)
            // D45: the task deleted on its own keeps its minutes too
            assertEquals(17, stats.minutes)
            assertEquals(10L, stats.minutesByItem[alpha])
        }

    @Test
    fun aRestoredRowGetsTheParentsItNeedsAndTheFilesValues() =
        runBlocking {
            apply(tree)
            planning.backlog.addToDay(id("B1"), TODAY)
            planning.days.setStatus(id("B1"), TODAY, OccurrenceStatus.DONE)
            planner.items.delete(id("B"))
            // the file no longer lists "Beta" above "Beta one", and it has a new subtask for the trashed "Gamma"
            planner.items.delete(id("C"))
            val next =
                importFile(
                    projectJson("P", "Research", taskJson("B1", "Beta one again")),
                    projectJson("Q", "Home", taskJson("C", "Gamma", "", taskJson("C1", "New"))),
                )

            val summary = apply(next)

            assertEquals(
                ImportSummary(tasksAdded = 1, unchanged = 2, reopened = 1, tasksRestored = 3, dayUnticks = 1),
                summary,
            )
            val all = items()
            assertEquals(setOf("A", "B", "B1", "C", "C1"), all.keys)
            assertEquals("Beta", all.getValue("B").title, "restored as a parent only")
            assertEquals("Beta one again", all.getValue("B1").title)
            assertEquals(all.getValue("B").id, all.getValue("B1").parentId)
            assertEquals(all.getValue("C").id, all.getValue("C1").parentId)
            assertEquals(OccurrenceStatus.OPEN, status("B1", TODAY))
        }

    /** Every id the import asks for is made to fail in turn: restores, renames and ticks all land together or not at all. */
    @Test
    fun aFailureAtAnyPointOfAReImportLeavesNothing() =
        runBlocking {
            apply(tree)
            planning.backlog.addToDay(id("A"), TODAY)
            planner.projects.delete(
                planner.projects
                    .observeAll()
                    .first()
                    .first()
                    .id,
            )
            val next =
                importFile(
                    projectJson("P", "Renamed", taskJson("A", "Alpha", DONE), taskJson("D", "Delta")),
                    projectJson("Q", "Home", taskJson("C", "Gamma 2")),
                )
            val tables = listOf("project", "item", "occurrence", "change_log", "field_clock", "meta")
            val before = tables.associateWith { t.rows(it) }
            var limit = 0
            var calls = 0
            var summary: ImportSummary? = null
            var round = 0
            while (summary == null) {
                calls = 0
                val prefix = "r${++round}"
                val failing =
                    Planner(
                        t.driver,
                        TestClock(t.clock.nowMs),
                        { TimeZone.UTC },
                        ids = { if (++calls > limit) error("disk full") else "$prefix-$calls" },
                        deviceIds = { "a" },
                        context = EmptyCoroutineContext,
                    )
                summary = runCatching { Planning(failing).importer.apply(next) }.getOrNull()
                if (summary == null) {
                    assertEquals(before, tables.associateWith { t.rows(it) }, "failed at id $limit")
                    limit++
                }
            }
            assertTrue(limit > 10)
            assertEquals(1, assertNotNull(summary).dayTicks)
        }
}
