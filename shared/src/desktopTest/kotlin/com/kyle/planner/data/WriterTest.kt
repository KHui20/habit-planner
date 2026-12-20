package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.sync.HlcClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class WriterTest {
    private val day = LocalDate(2026, 12, 20)
    private val synced = listOf("project", "item", "schedule", "occurrence", "time_entry", "settings", "day_setting", "field_clock")

    @Test
    fun writeAppendsOneChangePerFieldAndUpdatesTables() =
        runTest {
            val a = TestPlanner("a")
            a.planner.projects.create(Project("p", "Home"))
            a.planner.items.create(Item("i", ItemKind.TASK, "Write report", projectId = "p"))

            assertEquals(
                5L + 13L,
                a.planner.db.changeLogQueries
                    .count()
                    .executeAsOne(),
            )
            assertEquals(
                "Write report",
                a.planner.items
                    .get("i")
                    ?.title,
            )
            assertEquals(
                listOf("p"),
                a.planner.items
                    .observeAllOnce()
                    .map { it.projectId },
            )
            val lastHlc =
                Hlc.decode(
                    assertNotNull(
                        a.planner.db.metaQueries
                            .select()
                            .executeAsOne()
                            .last_hlc,
                    ),
                )
            assertEquals(a.planner.writer.lastHlc(), lastHlc)

            a.planner.items.update("i") { it.copy(title = "Write the report") }
            assertEquals(
                19L,
                a.planner.db.changeLogQueries
                    .count()
                    .executeAsOne(),
                "an update logs only changed fields",
            )
        }

    @Test
    fun anotherDeviceReplayingTheLogEndsInTheSameState() =
        runTest {
            val a = TestPlanner("a")
            a.buildSampleData()
            val log = a.planner.changes.all()

            val b = TestPlanner("b")
            val outcomes = b.planner.writer.applyRemote(log)
            assertEquals(List(log.size) { ApplyOutcome.WON }, outcomes)
            synced.forEach { assertEquals(a.rows(it), b.rows(it), it) }
            assertEquals(a.rows("change_log"), b.rows("change_log"))

            assertEquals(List(log.size) { ApplyOutcome.DUPLICATE }, b.planner.writer.applyRemote(log))
            assertEquals(
                log.size.toLong(),
                b.planner.db.changeLogQueries
                    .count()
                    .executeAsOne(),
            )
        }

    @Test
    fun replayInAnyOrderConverges() =
        runTest {
            val a = TestPlanner("a")
            a.buildSampleData()
            val log = a.planner.changes.all()
            val b = TestPlanner("b")
            b.planner.writer.applyRemote(log.shuffled(kotlin.random.Random(19)))
            synced.forEach { assertEquals(a.rows(it), b.rows(it), it) }
        }

    @Test
    fun remoteChangeFromTheFutureIsQuarantinedThenRetried() =
        runTest {
            val b = TestPlanner("b")
            val future = Hlc(b.clock.nowMs + HlcClock.DEFAULT_MAX_DRIFT_MS + 1.hours.inWholeMilliseconds, 0, "a")
            val change = Change("x1", "a", future, FieldKey("project", "p", "name"), JsonPrimitive("Later"))

            assertEquals(listOf(ApplyOutcome.QUARANTINED), b.planner.writer.applyRemote(listOf(change)))
            assertEquals(listOf(change), b.planner.changes.all())
            assertNull(b.planner.projects.get("p"))
            assertEquals(listOf(ApplyOutcome.QUARANTINED), b.planner.writer.retryQuarantined())

            b.clock.nowMs += 2.hours.inWholeMilliseconds
            assertEquals(listOf(ApplyOutcome.WON), b.planner.writer.retryQuarantined())
            assertEquals(
                "Later",
                b.planner.projects
                    .get("p")
                    ?.name,
            )
            assertEquals(emptyList(), b.planner.writer.retryQuarantined())
        }

    @Test
    fun invalidRemoteValuesAreRejectedAndInvalidLocalWritesRefused() =
        runTest {
            val b = TestPlanner("b")
            val now = Hlc(b.clock.nowMs, 0, "a")
            val bad =
                listOf(
                    Change("x1", "a", now, FieldKey("item", "i", "kind"), JsonPrimitive("CHORE")),
                    Change("x2", "a", now, FieldKey("occurrence", "not-an-occurrence-id", "status"), JsonPrimitive("DONE")),
                    Change("x3", "a", now, FieldKey("settings", "other", "dayStart"), JsonPrimitive("02:00")),
                )
            assertEquals(List(3) { ApplyOutcome.REJECTED }, b.planner.writer.applyRemote(bad))
            assertEquals(
                0L,
                b.planner.db.changeLogQueries
                    .count()
                    .executeAsOne(),
            )

            assertFailsWith<IllegalArgumentException> { b.planner.items.create(Item("i", ItemKind.TASK, "x", priority = 4)) }
            b.planner.items.create(Item("i", ItemKind.TASK, "x"))
            assertFailsWith<IllegalArgumentException> { b.planner.items.update("i") { it.copy(parentId = "i") } }
            assertFailsWith<IllegalArgumentException> { b.planner.settings.update { it.copy(timeZoneId = "Nowhere/City") } }
        }

    @Test
    fun deletingAnItemDeletesLiveSubtasksAndStopsTheirTimer() =
        runTest {
            val a = TestPlanner("a")
            a.planner.items.create(Item("parent", ItemKind.TASK, "Parent"))
            a.planner.items.create(Item("child", ItemKind.TASK, "Child", parentId = "parent"))
            a.planner.items.create(Item("grandchild", ItemKind.TASK, "Grandchild", parentId = "child"))
            a.planner.timeEntries.start("t1", OccurrenceId.of("grandchild", day), a.clock.now())
            assertEquals(2, a.planner.items.descendantCount("parent"))

            a.clock.nowMs += 5.minutes.inWholeMilliseconds
            a.planner.items.delete("parent")

            assertNull(a.planner.items.get("parent"))
            assertNull(a.planner.items.get("grandchild"))
            val entry =
                a.planner.db.timeEntryQueries
                    .selectById("t1")
                    .executeAsOne()
                    .toDomainOrNull()
            assertEquals(a.clock.now(), entry?.endedAt)
        }

    @Test
    fun remoteDeleteStopsThisDevicesTimerAtTheDeleteClock() =
        runTest {
            val b = TestPlanner("b")
            b.planner.items.create(Item("i", ItemKind.TASK, "Task"))
            b.planner.timeEntries.start("t1", OccurrenceId.of("i", day), b.clock.now())
            val deleteAt = b.clock.nowMs + 10.minutes.inWholeMilliseconds
            b.clock.nowMs += 20.minutes.inWholeMilliseconds

            val delete = Change("x1", "a", Hlc(deleteAt, 0, "a"), FieldKey("item", "i", "deleted"), JsonPrimitive(true))
            assertEquals(listOf(ApplyOutcome.WON), b.planner.writer.applyRemote(listOf(delete)))

            val entry =
                b.planner.db.timeEntryQueries
                    .selectById("t1")
                    .executeAsOne()
                    .toDomainOrNull()
            assertEquals(Instant.fromEpochMilliseconds(deleteAt), entry?.endedAt)
        }

    @Test
    fun oneTimerRunsAtATime() =
        runTest {
            val a = TestPlanner("a")
            a.planner.timeEntries.start("t1", OccurrenceId.of("i", day), a.clock.now())
            a.clock.nowMs += 60_000
            a.planner.timeEntries.start("t2", OccurrenceId.of("j", day), a.clock.now())
            assertEquals(
                listOf("t2"),
                a.planner.db.timeEntryQueries
                    .selectRunningRaw()
                    .executeAsList()
                    .map { it.id },
            )
            assertTrue(
                a.planner.timeEntries
                    .get("t1")
                    ?.running == false,
            )
        }

    private suspend fun TestPlanner.buildSampleData() {
        planner.projects.create(Project("p", "Work", color = 0xFF3366))
        planner.items.create(Item("i", ItemKind.TASK, "Report", projectId = "p", priority = 2, dueDate = day))
        planner.items.create(Item("s", ItemKind.TASK, "Outline", parentId = "i", defaultMinutes = 30))
        planner.items.create(Item("h", ItemKind.HABIT, "Walk", targetMinutes = 20, defaultStartTime = LocalTime(7, 0)))
        planner.schedules.create(Schedule("sc", "h", Recurrence.Weekdays(setOf(kotlinx.datetime.DayOfWeek.MONDAY)), day))
        planner.occurrences.update("i", day) { it.copy(plannedStart = LocalTime(9, 0), plannedMinutes = 45) }
        planner.occurrences.update("h", day) { it.copy(status = OccurrenceStatus.DONE, completedAt = clock.now()) }
        planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) }
        planner.writer.write { it.days.setCascade(day, false) }
        planner.timeEntries.start("t", OccurrenceId.of("i", day), clock.now())
        clock.nowMs += 90_000
        planner.timeEntries.stop("t", clock.now())
        planner.items.update("i") { it.copy(title = "Quarterly report") }
        planner.items.delete("s")
    }

    private suspend fun com.kyle.planner.data.repo.ItemRepo.observeAllOnce() = observeAll().first()
}
