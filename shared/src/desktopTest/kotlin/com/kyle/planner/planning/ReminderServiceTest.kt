package com.kyle.planner.planning

import com.kyle.planner.data.Planner
import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.data.TrashRef
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** 2026-12-24 (a Thursday) is today in [TestPlanner]. */
private val TODAY = LocalDate(2026, 12, 24)

private fun day(offset: Int) = TODAY.plus(offset, DateTimeUnit.DAY)

private fun at(
    h: Int,
    m: Int = 0,
) = LocalTime(h, m)

private val TABLES =
    listOf("item", "project", "schedule", "occurrence", "time_entry", "settings", "day_setting", "change_log", "field_clock", "meta")

/** The platform's alarms as a map; a reboot empties it and leaves the remembered list. */
private class FakeAlarms :
    AlarmPort,
    ReminderRegistry {
    val alarms = mutableMapOf<String, Instant>()
    var topUpAt: Instant? = null
    private var remembered = emptyList<Reminder>()

    override fun set(reminder: Reminder) {
        alarms[reminder.key] = reminder.fireAt
    }

    override fun cancel(key: String) {
        alarms.remove(key)
    }

    override fun setTopUp(at: Instant) {
        topUpAt = at
    }

    override fun cancelTopUp() {
        topUpAt = null
    }

    override fun load() = remembered

    override fun save(reminders: List<Reminder>) {
        remembered = reminders
    }

    fun reboot() {
        alarms.clear()
        topUpAt = null
    }
}

private class FakeShade(
    initial: List<String>,
) : ShownReminders {
    private val shown = initial.toMutableList()

    override fun keys() = shown.toList()

    override fun dismiss(key: String) {
        shown.remove(key)
    }
}

/** T-023: the alarms follow the database, whatever wrote it. The clock starts on 2026-12-24 at 07:00 UTC. */
class ReminderServiceTest {
    private val t = TestPlanner("a", TestClock(Instant.parse("2026-12-24T07:00:00Z").toEpochMilliseconds()))
    private val planner = t.planner
    private val planning = Planning(planner)
    private val fake = FakeAlarms()

    private suspend fun reschedule() = planning.reminders.reschedule(fake, fake)

    /** The alarms now, as "item:date time". */
    private suspend fun alarms(): List<String> {
        reschedule()
        return fake.alarms.entries
            .map { it.key + " " + it.value.toString().substring(5, 16) }
            .sorted()
    }

    private suspend fun item(
        id: String,
        minutes: Int? = 10,
        projectId: String? = null,
    ) = planner.items.create(Item(id, ItemKind.TASK, id, projectId = projectId, sortKey = id, reminderMinutesBefore = minutes))

    private suspend fun timed(
        id: String,
        date: LocalDate = TODAY,
        start: LocalTime = at(9),
        length: Int = 30,
    ) = planning.backlog.addToDay(id, date, start, length)

    private fun clockAt(text: String) {
        t.clock.nowMs = Instant.parse(text).toEpochMilliseconds()
    }

    private fun rows() = TABLES.associateWith { t.rows(it) }

    @Test
    fun acceptance3FiresAtEightFiftyMovesWithACascadeShiftSurvivesARebootAndIsCancelled(): Unit =
        runBlocking {
            item("a")
            timed("a")
            assertEquals(listOf("a:2026-12-24 12-24T08:50"), alarms())

            // cascade is on: an earlier line placed over it pushes it
            item("b", minutes = null)
            timed("b", start = at(8, 45), length = 60)
            assertEquals(listOf("a:2026-12-24 12-24T09:35"), alarms())
            planning.timeline.resize("b", TODAY, 30)
            assertEquals(listOf("a:2026-12-24 12-24T09:05"), alarms())

            fake.reboot()
            assertEquals(listOf("a:2026-12-24 12-24T09:05"), alarms(), "set again after a reboot")

            planning.days.setStatus("a", TODAY, OccurrenceStatus.DONE)
            assertEquals(emptyList(), alarms(), "done")
            planning.days.setStatus("a", TODAY, OccurrenceStatus.OPEN)
            assertEquals(listOf("a:2026-12-24 12-24T09:05"), alarms(), "unticked")

            planning.days.moveToDate("a", TODAY, day(1))
            val moved = alarms().single()
            assertTrue(moved.startsWith("a:2026-12-25 "), moved)
            planning.days.undoMove("a", TODAY)
            assertTrue(alarms().single().startsWith("a:2026-12-24 "))

            planner.items.delete("a")
            assertEquals(emptyList(), alarms(), "deleted")
            assertNull(fake.topUpAt, "nothing left that reminds")
            planner.trash.restore(TrashRef("a", false))
            assertEquals(1, alarms().size, "restored")
            assertNotNull(fake.topUpAt)
        }

    @Test
    fun skipRemoveAndATrashedProjectCancel(): Unit =
        runBlocking {
            planner.projects.create(Project("p", "P"))
            item("a", projectId = "p")
            item("b")
            timed("a")
            timed("b", start = at(11))
            assertEquals(2, alarms().size)
            planning.days.setStatus("b", TODAY, OccurrenceStatus.SKIPPED)
            assertEquals(listOf("a:2026-12-24 12-24T08:50"), alarms())
            planning.days.setStatus("b", TODAY, OccurrenceStatus.OPEN)
            planning.backlog.removeFromDay("b", TODAY)
            assertEquals(listOf("a:2026-12-24 12-24T08:50"), alarms())
            planner.projects.delete("p")
            assertEquals(emptyList(), alarms())
        }

    @Test
    fun schedulingAndItsProjectedLinesWriteNothing(): Unit =
        runBlocking {
            planner.items.create(
                Item("h", ItemKind.HABIT, "h", defaultStartTime = at(9), defaultMinutes = 10, reminderMinutesBefore = 0),
            )
            planner.schedules.create(Schedule("s", "h", Recurrence.Daily, TODAY))
            val before = rows()
            reschedule()
            clockAt("2026-12-27T09:00:00Z")
            assertNotNull(planning.reminders.notice("h", day(3), t.clock.now()))
            reschedule()
            assertEquals(before, rows())
        }

    @Test
    fun aRepeatingItemKeepsItsWindowFilledByTheTopUpWithoutTheAppBeingOpened(): Unit =
        runBlocking {
            planner.items.create(Item("h", ItemKind.HABIT, "h", defaultStartTime = at(9), reminderMinutesBefore = 0))
            planner.schedules.create(Schedule("s", "h", Recurrence.Daily, TODAY))
            assertEquals(Reminders.DAYS_AHEAD + 1, alarms().size)
            assertEquals(t.clock.now() + 1.days, fake.topUpAt)
            t.clock.nowMs += 45.days.inWholeMilliseconds
            val later = alarms()
            assertEquals("h:2027-02-07 02-07T09:00", later.first())
            assertEquals(Reminders.DAYS_AHEAD + 1, later.size, "the past ones are gone")
        }

    @Test
    fun aFarOneOffIsNotSetYetButTheTopUpStaysSoThatItWillBe(): Unit =
        runBlocking {
            item("a")
            timed("a", date = day(90))
            assertEquals(emptyList(), alarms())
            assertNotNull(fake.topUpAt)
            t.clock.nowMs += 70.days.inWholeMilliseconds
            assertEquals(1, alarms().size)
        }

    @Test
    fun theDayStartAndTheSyncedTimeZoneReschedule(): Unit =
        runBlocking {
            item("a", minutes = 0)
            timed("a", start = at(1))
            assertEquals(emptyList(), alarms(), "01:00 on the 24th is past at 07:00")
            planner.settings.update { it.copy(dayStart = at(2)) }
            assertEquals(listOf("a:2026-12-24 12-25T01:00"), alarms())
            planner.settings.update { it.copy(timeZoneId = "Europe/Paris") }
            assertEquals(listOf("a:2026-12-24 12-25T00:00"), alarms())
        }

    @Test
    fun aChangeOfTheDeviceZoneMovesTheAlarmAndNeverRingsForThePast(): Unit =
        runBlocking {
            var zone: TimeZone = TimeZone.UTC
            val own = Planner(t.driver, t.clock, { zone }, context = EmptyCoroutineContext)
            val service = Planning(own).reminders
            item("a", minutes = 0)
            timed("a")
            service.reschedule(fake, fake)
            assertEquals(Instant.parse("2026-12-24T09:00:00Z"), fake.alarms.values.single())
            zone = TimeZone.of("Asia/Tokyo") // 09:00 there was seven hours ago
            service.reschedule(fake, fake)
            assertTrue(fake.alarms.isEmpty())
        }

    @Test
    fun aChangedOrClearedReminderResetsTheAlarmAndTheClearingIsLogged(): Unit =
        runBlocking {
            item("a")
            timed("a")
            planner.items.update("a") { it.copy(reminderMinutesBefore = 0) }
            assertEquals(listOf("a:2026-12-24 12-24T09:00"), alarms())
            planner.items.update("a") { it.copy(reminderMinutesBefore = null) }
            assertEquals(emptyList(), alarms())
            assertNull(fake.topUpAt)
            assertNull(planner.items.get("a")?.reminderMinutesBefore)
            val logged = t.rows("change_log").filter { row -> "reminderMinutesBefore" in row }
            assertEquals(3, logged.size, "10, 0 and null")
            assertEquals(1, logged.count { "null" in it })
        }

    @Test
    fun aCopyOfATaskKeepsTheReminderAndASubtaskStartsWithout(): Unit =
        runBlocking {
            val env = AppEnv(planner)
            item("a")
            timed("a")
            val line =
                planning.days
                    .day(TODAY)
                    .lines
                    .single()
            Commands.copyTo(env, line, day(1))
            val times = alarms()
            assertEquals(listOf("12-24T08:50", "12-25T08:50"), times.map { it.substringAfter(' ') }.sorted())
            val child = Commands.addSubtask(env, checkNotNull(planner.items.get("a")), "child")
            assertNull(planner.items.get(child.id)?.reminderMinutesBefore)
            planning.copy.copyDay(TODAY, day(2))
            assertEquals(3, alarms().size)
        }

    @Test
    fun anImportThatFinishesATaskCancelsItsLinesAndLeavesTheReminderSetting(): Unit =
        runBlocking {
            fun file(done: Boolean) = ImportFile(listOf(ImportProject("x:p", "P", tasks = listOf(ImportTask("x:t", "T", done = done)))))
            planning.importer.apply(file(false))
            val task =
                planner.items
                    .loadDisplayTree()
                    .single()
            planner.items.update(task.id) { it.copy(reminderMinutesBefore = 0) }
            timed(task.id)
            assertEquals(1, alarms().size)
            planning.importer.apply(file(true))
            assertEquals(emptyList(), alarms())
            assertEquals(0, planner.items.get(task.id)?.reminderMinutesBefore)

            // D59: added to another day after the import, that line shows unticked, so it reminds
            timed(task.id, date = day(1))
            assertEquals(1, alarms().size)

            // D59: and so do the days of a repeating task that show unticked
            planner.schedules.create(Schedule("s", task.id, Recurrence.Daily, day(2), endDate = day(3)))
            planner.items.update(task.id) { it.copy(defaultStartTime = at(9)) }
            planning.importer.apply(file(true))
            val today =
                planning.days
                    .day(TODAY)
                    .lines
                    .single()
            assertEquals(OccurrenceStatus.DONE, today.status, "the import's done state stands")
            assertEquals(3, alarms().size)
        }

    @Test
    fun aStubLeftByThePurgeHasNoReminder(): Unit =
        runBlocking {
            item("a")
            timed("a")
            planning.timeLog.logTime("a", TODAY, 5)
            planner.items.delete("a")
            t.clock.nowMs += 31.days.inWholeMilliseconds
            assertEquals(setOf("a"), planner.trash.purge().stubbedItems)
            assertNull(
                planner.db.itemQueries
                    .selectById("a")
                    .executeAsOne()
                    .reminder_minutes_before,
            )
            assertEquals(emptyList(), alarms())
        }

    private suspend fun weeklyHabit(times: Int) {
        planner.items.create(Item("h", ItemKind.HABIT, "h", defaultStartTime = at(9), reminderMinutesBefore = 0))
        planner.schedules.create(Schedule("s", "h", Recurrence.TimesPerWeek(times), day(-21)))
    }

    /** The days of this week (Monday the 21st to Sunday the 27th) that have an alarm. */
    private suspend fun thisWeek(): List<Int> {
        reschedule()
        return fake.alarms.keys
            .map { LocalDate.parse(it.substringAfter(':')) }
            .filter { it in day(-3)..day(3) }
            .map { it.day }
            .sorted()
    }

    @Test
    fun aHabitsMetQuotaSilencesItForTheWeekAndUntickingBringsItBack(): Unit =
        runBlocking {
            weeklyHabit(times = 2)
            assertEquals(listOf(24, 25, 26, 27), thisWeek())
            planning.days.setStatus("h", day(-3), OccurrenceStatus.DONE)
            assertEquals(listOf(24, 25, 26, 27), thisWeek(), "one of two")
            planning.days.setStatus("h", day(-2), OccurrenceStatus.DONE)
            val before = rows()
            assertEquals(emptyList(), thisWeek(), "met")
            assertTrue("h:${day(4)}" in fake.alarms.keys, "next week resumes")
            clockAt("2026-12-24T09:00:00Z")
            assertNull(planning.reminders.notice("h", TODAY, t.clock.now()), "an alarm already on its way shows nothing")
            assertEquals(before, rows(), "scheduling writes nothing")
            clockAt("2026-12-24T07:00:00Z")
            planning.days.setStatus("h", day(-2), OccurrenceStatus.OPEN)
            assertEquals(listOf(24, 25, 26, 27), thisWeek(), "below the quota again")
        }

    @Test
    fun theQuotaCountsTicksFromBeforeTheDaysThatAreLookedAt(): Unit =
        runBlocking {
            weeklyHabit(times = 2)
            // last Thursday's line, pushed a week on, would ring today at 09:00
            planner.writer.write {
                it.writeOccurrence(Occurrence("h", day(-7), plannedStart = at(9), startDayOffset = 7))
            }
            reschedule()
            assertTrue("h:${day(-7)}" in fake.alarms.keys)
            // that week (the 14th to the 20th) is met by ticks on Monday and Tuesday, before the window's first day
            planning.days.setStatus("h", day(-10), OccurrenceStatus.DONE)
            planning.days.setStatus("h", day(-9), OccurrenceStatus.DONE)
            reschedule()
            assertTrue("h:${day(-7)}" !in fake.alarms.keys)
        }

    @Test
    fun aShownNotificationGoesWhenItsLineIsDealtWithAndOtherwiseStays(): Unit =
        runBlocking {
            planner.projects.create(Project("p", "P"))
            listOf("done", "skipped", "moved", "removed", "kept", "retimed", "off").forEachIndexed { n, id ->
                item(id)
                timed(id, start = at(9 + n))
            }
            item("inProject", projectId = "p")
            timed("inProject", start = at(17))
            val ids = listOf("done", "skipped", "moved", "removed", "kept", "retimed", "off", "inProject")
            val screen = FakeShade(ids.map { "$it:$TODAY" } + "unrelated")

            planning.reminders.dismissOutdated(screen)
            assertEquals(9, screen.keys().size, "opening the app clears nothing")

            planning.days.setStatus("done", TODAY, OccurrenceStatus.DONE)
            planning.days.setStatus("skipped", TODAY, OccurrenceStatus.SKIPPED)
            planning.days.moveToDate("moved", TODAY, day(1))
            planning.backlog.removeFromDay("removed", TODAY)
            planning.timeline.setTimeFrame("retimed", TODAY, at(20), 30)
            planner.items.update("off") { it.copy(reminderMinutesBefore = null) }
            planner.projects.delete("p")
            val before = rows()
            planning.reminders.dismissOutdated(screen)
            assertEquals(listOf("kept:$TODAY", "retimed:$TODAY", "off:$TODAY", "unrelated"), screen.keys())
            assertEquals(before, rows())
        }

    @Test
    fun anImportThatTicksALineClearsItsNotification(): Unit =
        runBlocking {
            fun file(done: Boolean) = ImportFile(listOf(ImportProject("x:p", "P", tasks = listOf(ImportTask("x:t", "T", done = done)))))
            planning.importer.apply(file(false))
            val task =
                planner.items
                    .loadDisplayTree()
                    .single()
            timed(task.id)
            val screen = FakeShade(listOf("${task.id}:$TODAY"))
            planning.importer.apply(file(true))
            planning.reminders.dismissOutdated(screen)
            assertEquals(emptyList(), screen.keys())
        }

    @Test
    fun aFiredAlarmShowsOnlyWhileItStillStands(): Unit =
        runBlocking {
            item("a")
            timed("a")
            val at = Instant.parse("2026-12-24T08:50:00Z")
            assertNull(planning.reminders.notice("a", TODAY, at), "far too early")
            t.clock.nowMs = at.toEpochMilliseconds()
            val notice = assertNotNull(planning.reminders.notice("a", TODAY, at))
            assertEquals(Triple("a", at(9), 10), Triple(notice.title, notice.start, notice.minutesBefore))
            t.clock.nowMs = (at + 2.hours).toEpochMilliseconds()
            assertNotNull(planning.reminders.notice("a", TODAY, at), "delivered late")
            assertNull(planning.reminders.notice("a", TODAY, at - 1.minutes), "set for another time")
            t.clock.nowMs = (at + Reminders.MAX_LATE + 1.minutes).toEpochMilliseconds()
            assertNull(planning.reminders.notice("a", TODAY, at))
            t.clock.nowMs = at.toEpochMilliseconds()
            planning.days.setStatus("a", TODAY, OccurrenceStatus.DONE)
            assertNull(planning.reminders.notice("a", TODAY, at))
        }

    @Test
    fun anAlarmThatIsDueIsNotCancelledByARescheduleJustBeforeItArrives(): Unit =
        runBlocking {
            item("a")
            timed("a")
            reschedule()
            clockAt("2026-12-24T08:52:00Z")
            reschedule()
            assertEquals(setOf("a:2026-12-24"), fake.alarms.keys)
        }

    @Test
    fun changesAreAnnouncedSoThatThePlatformReschedules(): Unit =
        runBlocking {
            item("a")
            val seen = Channel<Unit>(Channel.UNLIMITED)
            val job = launch(start = CoroutineStart.UNDISPATCHED) { planning.reminders.observeChanges().collect { seen.send(Unit) } }

            suspend fun next() = withTimeout(5_000) { seen.receive() }
            next()
            timed("a")
            next()
            planner.settings.update { it.copy(dayStart = at(2)) }
            next()
            planner.items.delete("a")
            next()
            job.cancel()
        }
}
