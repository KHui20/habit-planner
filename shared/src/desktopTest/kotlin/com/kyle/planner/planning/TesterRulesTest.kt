@file:Suppress("FunctionNaming", "MaxLineLength", "LongMethod")

package com.kyle.planner.planning

import com.kyle.planner.data.ApplyOutcome
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The TestClock starts at 2026-12-24T10:00Z, a Thursday. */
private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private const val HOUR = 3_600_000L

/** Tester (T-020): rules of docs/spec/behaviour-rules.md that need the whole service stack. */
class TesterRulesTest {
    private val TestPlanner.planning get() = Planning(planner)

    private suspend fun TestPlanner.item(
        id: String,
        kind: ItemKind = ItemKind.TASK,
        priority: Int = 0,
        due: LocalDate? = null,
        parent: String? = null,
    ) = planner.items.create(Item(id, kind, id, sortKey = id, priority = priority, dueDate = due, parentId = parent))

    @Test
    fun s1_theDayStartGovernsMissedStreaksStatsAndWhereTimeIsCounted() =
        runTest {
            // Friday 01:00 with a 02:00 day start is still Thursday
            val t = TestPlanner("d", TestClock(1_798_106_400_000 + 15 * HOUR))
            t.planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) }
            val p = t.planning
            t.item("task")
            t.item("habit", ItemKind.HABIT)
            t.planner.schedules.create(Schedule("s", "habit", Recurrence.Daily, day(-1)))
            p.backlog.addToDay("task", TODAY)
            p.days.setStatus("habit", day(-1), OccurrenceStatus.DONE)
            p.days.setStatus("habit", TODAY, OccurrenceStatus.DONE)
            val entry = p.days.startTimer("task", TODAY)
            t.clock.nowMs += 30 * 60_000
            p.days.stopTimer(entry.id)

            assertEquals(TODAY, t.planner.today())
            assertEquals(emptyList(), p.days.day(TODAY).missed)
            assertEquals(
                false,
                p.days
                    .day(TODAY)
                    .lines
                    .first { it.item.id == "task" }
                    .missed,
            )
            assertEquals(Streak(2, StreakUnit.DAYS), p.stats.streaks().getValue("habit"))
            assertEquals(
                0,
                p.stats
                    .summary(day(-1), TODAY)
                    .completion.missed,
                "today is not judged yet",
            )
            assertEquals(mapOf(TODAY to 30L, day(1) to 0L), p.stats.summary(TODAY, day(1)).minutesByDay)

            t.clock.nowMs += HOUR // 02:30: now it is Friday
            assertEquals(day(1), t.planner.today())
            assertEquals(
                listOf("task"),
                p.days
                    .day(day(1))
                    .missed
                    .map { it.item.id },
            )
            assertEquals(
                1,
                p.stats
                    .summary(day(-1), day(1))
                    .completion.missed,
            )
            assertEquals(30L, p.stats.summary(TODAY, TODAY).minutes, "the time stays on Thursday")
            t.driver.close()
        }

    @Test
    fun s1_theTimeZoneOverrideIsASyncedSetting() =
        runTest {
            val a = TestPlanner("a")
            val b = TestPlanner("b")
            a.planner.settings.update { it.copy(timeZoneId = "America/Vancouver") }
            b.planner.writer.applyRemote(a.planner.changes.all())
            assertEquals(
                "America/Vancouver",
                b.planner.settings
                    .get()
                    .timeZoneId,
            )
            a.driver.close()
            b.driver.close()
        }

    @Test
    fun s2_futureOccurrencesAreGeneratedOnDemandAndStoredOnlyWhenSomethingIsRecorded() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.item("h", ItemKind.HABIT)
            t.planner.schedules.create(Schedule("s", "h", Recurrence.Daily, TODAY))
            for (offset in listOf(0, 1, 400)) {
                assertEquals(
                    listOf("h"),
                    p.days
                        .day(day(offset))
                        .lines
                        .map { it.item.id },
                )
            }
            p.stats.streaks()
            p.stats.summary(day(-7), day(30))
            assertEquals(emptyList(), t.rows("occurrence"), "looking stores nothing")
            p.days.setStatus("h", day(1), OccurrenceStatus.DONE)
            assertEquals(1, t.rows("occurrence").size)
            t.driver.close()
        }

    @Test
    fun s4_newDaysFollowTheCascadeDefaultAndEachDayCanOverrideIt() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            assertTrue(p.days.day(TODAY).cascadeTimes, "on for new days out of the box")
            p.timeline.setCascade(day(1), false)
            t.planner.settings.update { it.copy(cascadeDefault = false) }
            p.timeline.setCascade(day(2), true)
            assertEquals(listOf(false, false, true), (0..2).map { p.days.day(day(it)).cascadeTimes })
            // with the default off, adding into an occupied slot leaves both where they are
            t.item("a")
            t.item("b")
            p.backlog.addToDay("a", TODAY, LocalTime(9, 0), 60)
            p.backlog.addToDay("b", TODAY, LocalTime(9, 0), 60)
            assertEquals(
                listOf(LocalTime(9, 0), LocalTime(9, 0)),
                p.days
                    .day(TODAY)
                    .timed
                    .map { it.start },
            )
            t.driver.close()
        }

    @Test
    fun s5_aPushedLineSettlesAtTheEarliestFreeTimeAtOrAfterItsOldOne() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            listOf("a", "x", "blocker").forEach { t.item(it) }
            p.backlog.addToDay("a", day(1), LocalTime(9, 0), 30)
            p.backlog.addToDay("x", TODAY, LocalTime(8, 45), 60)
            p.days.moveToTomorrow("x", TODAY) // pushes a to 09:45
            assertEquals(
                LocalTime(9, 45),
                p.days
                    .day(day(1))
                    .timed
                    .single { it.item.id == "a" }
                    .start,
            )
            // the user removes x's copy's slot partly: a new line now sits over a's old time
            p.timeline.setTimeFrame("x", day(1), LocalTime(12, 0), 60)
            p.backlog.addToDay("blocker", day(1), LocalTime(8, 50), 20) // 08:50-09:10
            val before =
                p.days
                    .day(day(1))
                    .timed
                    .associate { it.item.id to it.start }
            assertTrue(p.days.undoMove("x", TODAY))
            val after =
                p.days
                    .day(day(1))
                    .timed
                    .associate { it.item.id to it.start }
            assertEquals(LocalTime(9, 10), after.getValue("a"), "from $before: first free time after 09:00")
            assertEquals(before.getValue("blocker"), after.getValue("blocker"))
            t.driver.close()
        }

    @Test
    fun s7_theMasterListHoldsUnscheduledTasksSortedByPriorityThenDueDate() =
        runTest {
            val t = TestPlanner("d")
            val p = t.planning
            t.planner.projects.create(Project("w", "Work", sortKey = "w"))
            t.item("low", priority = 1)
            t.item("high", priority = 3)
            t.item("mediumLater", priority = 2, due = day(9))
            t.item("mediumSoon", priority = 2, due = day(1))
            t.item("mediumNoDate", priority = 2)
            t.item("none")
            t.item("scheduled", priority = 3)
            t.item("done", priority = 3)
            t.item("habit", ItemKind.HABIT, priority = 3)
            p.backlog.addToDay("scheduled", TODAY)
            p.days.setStatus("done", TODAY, OccurrenceStatus.DONE)
            val inbox =
                p.backlog
                    .observeBacklog()
                    .first()
                    .single()
            assertNull(inbox.project)
            assertEquals(listOf("high", "mediumSoon", "mediumLater", "mediumNoDate", "low", "none"), inbox.entries.map { it.item.id })
            // project -> task -> subtask
            t.planner.items.create(Item("root", ItemKind.TASK, "root", projectId = "w"))
            t.item("sub", parent = "root")
            t.item("subsub", parent = "sub")
            val work =
                p.backlog
                    .observeTree()
                    .first()
                    .single { it.project?.id == "w" }
            assertEquals(
                "root",
                work.roots
                    .single()
                    .item.id,
            )
            assertEquals(
                "subsub",
                work.roots
                    .single()
                    .children
                    .single()
                    .children
                    .single()
                    .item.id,
            )
            t.driver.close()
        }

    @Test
    fun s9_everyWriteAppendsOneChangeRowPerChangedFieldWithARisingClockAndDeletesAreTombstones() =
        runTest {
            val t = TestPlanner("d")
            t.item("i")
            val before = t.planner.changes.all()
            t.planner.items.update("i") { it.copy(title = "renamed") }
            val added = t.planner.changes.all() - before.toSet()
            assertEquals(listOf(FieldKey("item", "i", "title")), added.map { it.key })
            assertTrue(added.single().hlc > before.maxOf { it.hlc })
            t.planner.items.update("i") { it.copy(title = "renamed") }
            assertEquals(
                before.size + 1,
                t.planner.changes
                    .all()
                    .size,
                "writing the same value logs nothing",
            )
            t.planner.items.delete("i")
            val tombstone =
                t.planner.changes
                    .all()
                    .last()
            assertEquals(FieldKey("item", "i", "deleted") to JsonPrimitive(true), tombstone.key to tombstone.value)
            assertEquals(1, t.rows("item").size, "the row stays")
            assertNull(t.planner.items.get("i"))
            t.driver.close()
        }

    @Test
    fun s9_theMetaRowExistsFromTheStartWithTheDeviceId() =
        runTest {
            val t = TestPlanner("device-9")
            assertEquals("device-9", t.rows("meta").single()[1])
            assertNotNull(t.planner.writer.lastHlc())
            t.driver.close()
        }

    @Test
    fun s9_localAndRemoteWritesUseTheSameValidators() =
        runTest {
            val t = TestPlanner("d")
            val bad: List<Pair<FieldKey, JsonElement>> =
                listOf(
                    FieldKey("item", "i", "kind") to JsonPrimitive("CHORE"),
                    FieldKey("item", "i", "dueDate") to JsonPrimitive("tomorrow"),
                    FieldKey("item", "i", "priority") to JsonPrimitive("high"),
                    FieldKey("occurrence", "no-date", "status") to JsonPrimitive("DONE"),
                    FieldKey("occurrence", "i:2026-12-24", "status") to JsonPrimitive("LATER"),
                    FieldKey("schedule", "s", "rule") to JsonPrimitive("{\"type\":\"everyNDays\",\"n\":0,\"anchor\":\"2026-01-01\"}"),
                )
            val outcomes =
                t.planner.writer.applyRemote(
                    bad.mapIndexed { i, (key, value) -> Change("c$i", "x", Hlc(t.clock.nowMs, i, "x"), key, value) },
                )
            assertEquals(List(bad.size) { ApplyOutcome.REJECTED }, outcomes)
            assertEquals(emptyList(), t.planner.changes.all(), "a rejected change is not logged")
            // the same values through the local write path
            assertFailsWith<IllegalArgumentException> { t.planner.items.create(Item("i", ItemKind.TASK, "x", priority = 9)) }
            assertFailsWith<IllegalArgumentException> {
                t.planner.schedules.create(
                    Schedule("s", "i", Recurrence.EveryNDays(0, TODAY), TODAY),
                )
            }
            assertEquals(emptyList(), t.planner.changes.all())
            t.driver.close()
        }

    @Test
    fun s10_androidBuildKeepsItsSdkLevelsIdAndLabel() {
        val root = File(System.getProperty("planner.specDir")).parentFile.parentFile
        val versions = File(root, "gradle/libs.versions.toml").readText()
        for (line in listOf("android-minSdk = \"26\"", "android-targetSdk = \"36\"", "android-compileSdk = \"37\"")) {
            assertTrue(line in versions, line)
        }
        val app = File(root, "androidApp/build.gradle.kts").readText()
        assertTrue("applicationId = \"com.kyle.planner\"" in app)
        assertTrue("libs.versions.android.minSdk" in app && "libs.versions.android.targetSdk" in app)
        val strings = File(root, "androidApp/src/main/res/values/strings.xml").readText()
        assertTrue("<string name=\"app_name\">Planner</string>" in strings, strings)
        val manifest = File(root, "androidApp/src/main/AndroidManifest.xml").readText()
        assertTrue("android:label=\"@string/app_name\"" in manifest)
    }
}
