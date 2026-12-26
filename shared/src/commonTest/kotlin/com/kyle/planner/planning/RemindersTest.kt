package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Settings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val UTC = TimeZone.UTC
private val NEW_YORK = TimeZone.of("America/New_York")

private fun day(n: Int) = MON.plus(n, DateTimeUnit.DAY)

private fun instant(text: String) = Instant.parse(text)

private fun Item.reminding(minutes: Int? = 0) = copy(reminderMinutesBefore = minutes)

/** T-023: which alarms should exist. MON is 2026-12-21. */
class RemindersTest {
    private val morning = instant("2026-12-21T07:00:00Z")

    private fun fireTimes(
        data: PlanningData,
        now: Instant = morning,
        zone: TimeZone = UTC,
        max: Int = Reminders.MAX_ALARMS,
    ) = Reminders.upcoming(data, now, zone, max).map { it.fireAt.toString() }

    private fun one(
        minutes: Int? = 10,
        status: OccurrenceStatus = OccurrenceStatus.OPEN,
        start: Int? = 9,
    ) = planningData(
        listOf(task("a").reminding(minutes)),
        listOf(line("a", start = start?.let { at(it) }, status = status)),
    )

    @Test
    fun tenMinutesBeforeNineFiresAtEightFiftyAndAtStartAtNine() {
        assertEquals(listOf("2026-12-21T08:50:00Z"), fireTimes(one(10)))
        assertEquals(listOf("2026-12-21T09:00:00Z"), fireTimes(one(0)))
        assertEquals(listOf("2026-12-20T09:00:00Z"), fireTimes(one(1440), instant("2026-12-20T00:00:00Z")))
    }

    @Test
    fun offUntimedDoneSkippedMovedRemovedAndArchivedLinesDoNotRemind() {
        assertTrue(fireTimes(one(null)).isEmpty())
        assertTrue(fireTimes(one(start = null)).isEmpty())
        for (status in listOf(OccurrenceStatus.DONE, OccurrenceStatus.SKIPPED, OccurrenceStatus.MOVED)) {
            assertTrue(fireTimes(one(status = status)).isEmpty(), "$status")
        }
        val removed = planningData(listOf(task("a").reminding()), listOf(line("a", start = at(9)).copy(deleted = true)))
        assertTrue(fireTimes(removed).isEmpty())
        val archived = planningData(listOf(task("a").reminding().copy(archived = true)), listOf(line("a", start = at(9))))
        assertTrue(fireTimes(archived).isEmpty())
        // a deleted item is not in the snapshot at all; its line alone says nothing
        assertTrue(fireTimes(planningData(emptyList(), listOf(line("a", start = at(9))))).isEmpty())
    }

    @Test
    fun projectedLinesRemindFromTheDefaultTimeWithoutBeingStored() {
        val data =
            planningData(
                listOf(task("a", defaultStart = at(9)).reminding(10)),
                schedules = listOf(daily("a", from = MON)),
            )
        val times = fireTimes(data)
        assertEquals("2026-12-21T08:50:00Z", times[0])
        assertEquals("2026-12-22T08:50:00Z", times[1])
        assertEquals(Reminders.DAYS_AHEAD + 1, times.size, "today and the days ahead")
    }

    @Test
    fun aLinesOwnTimeAndItsStatusReplaceTheDefaultOfItsDay() {
        val data =
            planningData(
                listOf(task("a", defaultStart = at(9)).reminding(0)),
                listOf(line("a", MON, start = at(15, 30)), line("a", day(1), status = OccurrenceStatus.DONE), line("a", day(2))),
                listOf(daily("a", from = MON, end = day(3))),
            )
        // Monday re-timed, Tuesday done, Wednesday stored without a time, Thursday projected
        assertEquals(listOf("2026-12-21T15:30:00Z", "2026-12-24T09:00:00Z"), fireTimes(data))
    }

    @Test
    fun timesBeforeTheDayStartAndLinesPushedPastTheDayFallOnLaterCalendarDates() {
        val items = listOf(task("a").reminding(), task("b").reminding())
        val early = planningData(items, listOf(line("a", start = at(1)), line("b", start = at(3))), settings = Settings(dayStart = at(2)))
        assertEquals(listOf("2026-12-21T03:00:00Z", "2026-12-22T01:00:00Z"), fireTimes(early, instant("2026-12-21T02:00:00Z")))
        val pushed = planningData(items, listOf(line("a", start = at(0, 30), offset = 1), line("b", day(-2), at(10), offset = 2)))
        assertEquals(listOf("2026-12-21T10:00:00Z", "2026-12-22T00:30:00Z"), fireTimes(pushed))
    }

    @Test
    fun aClockChangeKeepsTheWallClockTime() {
        fun nine(
            date: LocalDate,
            hour: Int,
        ) = Reminders
            .startOf(date, at(hour, 30), 0, at(0), NEW_YORK)
            .toString()
        // New York: UTC-5, then UTC-4 from 2027-03-14 02:00, and UTC-5 again from 2027-11-07 02:00
        assertEquals("2027-03-13T14:30:00Z", nine(LocalDate(2027, 3, 13), 9))
        assertEquals("2027-03-14T13:30:00Z", nine(LocalDate(2027, 3, 14), 9))
        assertEquals("2027-03-14T07:30:00Z", nine(LocalDate(2027, 3, 14), 2), "02:30 does not exist: an hour later")
        assertEquals("2027-11-07T05:30:00Z", nine(LocalDate(2027, 11, 7), 1), "01:30 happens twice: the first")
    }

    @Test
    fun anotherZoneGivesAnotherInstantAndTheOldAlarmIsReplaced() {
        val data = one(0)
        val set = Reminders.plan(emptyList(), data, morning, UTC).set
        val moved = Reminders.plan(set, data, morning, NEW_YORK)
        assertEquals(listOf("2026-12-21T14:00:00Z"), moved.set.map { it.fireAt.toString() })
        assertEquals(emptyList(), moved.cancel, "the same line: setting it again replaces the alarm")
    }

    @Test
    fun nothingPastIsSetAndAnAlarmThatNoLongerStandsIsCancelled() {
        val set = Reminders.plan(emptyList(), one(10), morning, UTC).set
        val gone = Reminders.plan(set, one(10, OccurrenceStatus.DONE), morning, UTC)
        assertEquals(emptyList(), gone.set)
        assertEquals(listOf("a:2026-12-21"), gone.cancel)
        assertTrue(fireTimes(one(10), instant("2026-12-21T08:50:00Z")).isEmpty(), "the instant itself is past")
    }

    @Test
    fun anAlarmThatIsDueButPerhapsNotDeliveredIsLeftPendingWhileItStands() {
        val set = Reminders.plan(emptyList(), one(10), morning, UTC).set
        val soon = instant("2026-12-21T08:55:00Z")
        val due = Reminders.plan(set, one(10), soon, UTC)
        assertEquals(set, due.keep)
        assertEquals(emptyList(), due.set)
        assertEquals(emptyList(), due.cancel)
        val ticked = Reminders.plan(set, one(10, OccurrenceStatus.DONE), soon, UTC)
        assertEquals(emptyList(), ticked.keep)
        assertEquals(listOf("a:2026-12-21"), ticked.cancel)
        val stale = Reminders.plan(set, one(10), soon + Reminders.MAX_LATE, UTC)
        assertEquals(listOf("a:2026-12-21"), stale.cancel)
        val retimed = Reminders.plan(set, one(10, start = 8), soon, UTC)
        assertEquals(listOf("a:2026-12-21"), retimed.cancel, "moved earlier than now: nothing to ring")
    }

    @Test
    fun onlyTheSoonestAreSetAndTheRestFollow() {
        val items = (0 until 60).map { task("i$it", defaultStart = at(9)).reminding() }
        val data = planningData(items, schedules = items.map { daily(it.id, from = MON) })
        val set = Reminders.upcoming(data, morning, UTC)
        assertEquals(Reminders.MAX_ALARMS, set.size)
        assertEquals(set.sortedBy { it.fireAt }, set)
        assertEquals(day(1), set.last().date)
        val later = Reminders.plan(set, data, instant("2026-12-21T09:30:00Z"), UTC)
        assertEquals(day(2), later.set.last().date)
    }

    @Test
    fun aWeeklyRuleIsFoundWellAhead() {
        val rule = Recurrence.EveryNDays(21, MON)
        val data = planningData(listOf(habit("h").copy(defaultStartTime = at(9)).reminding()), schedules = listOf(daily("h", MON, rule)))
        assertEquals(listOf("2026-12-21T09:00:00Z", "2027-01-11T09:00:00Z"), fireTimes(data))
    }

    /** MON..day(6) is one week; a 3-a-week habit every day at 09:00, ticked on [done]. */
    private fun quotaWeek(
        vararg done: Int,
        settings: Settings = Settings(),
        start: Int = at(9).hour,
    ) = planningData(
        listOf(habit("h").copy(defaultStartTime = at(start)).reminding()),
        done.map { line("h", day(it), at(start), status = OccurrenceStatus.DONE) },
        listOf(daily("h", from = day(-14), rule = Recurrence.TimesPerWeek(3))),
        settings = settings,
    )

    private fun dates(
        data: PlanningData,
        now: Instant = morning,
    ) = Reminders.upcoming(data, now, UTC).map { it.date }

    @Test
    fun aMetQuotaSilencesTheRestOfItsWeekOnly() {
        assertEquals((0..6).map { day(it) }, dates(quotaWeek()).take(7))
        assertEquals(listOf(day(2), day(3)), dates(quotaWeek(0, 1)).take(2), "two of three")
        assertEquals(day(7), dates(quotaWeek(0, 1, 2), instant("2026-12-23T07:00:00Z")).first(), "next Monday")
        assertEquals(day(7), dates(quotaWeek(4, 5, 6)).first(), "ticks on later days of the week count too")
        // three ticks spread over two weeks fill neither
        assertEquals(day(2), dates(quotaWeek(-1, 0, 1)).first())
        assertNull(Reminders.on(quotaWeek(0, 1, 2), "h", day(3), UTC))
    }

    @Test
    fun theQuotaWeekIsThatOfTheLinesDayNotOfTheClockTime() {
        // day start 02:00: Sunday's 01:00 line rings on Monday's calendar date and still belongs to the met week
        val data = quotaWeek(0, 1, 2, settings = Settings(dayStart = at(2)), start = 1)
        assertEquals(day(7), dates(data, instant("2026-12-27T03:00:00Z")).first())
    }

    @Test
    fun onlyATickedSkippedMovedOrGoneLineLosesItsNotification() {
        val shown = listOf("a:2026-12-21")

        fun outdated(data: PlanningData) = Reminders.outdated(shown, data).isNotEmpty()

        assertEquals(false, outdated(one(10)))
        for (status in listOf(OccurrenceStatus.DONE, OccurrenceStatus.SKIPPED, OccurrenceStatus.MOVED)) {
            assertEquals(true, outdated(one(status = status)), "$status")
        }
        assertEquals(true, outdated(planningData(emptyList(), listOf(line("a", start = at(9))))), "item deleted")
        assertEquals(true, outdated(planningData(listOf(task("a").reminding()), emptyList())), "line removed")
        assertEquals(false, outdated(one(null)), "reminder switched off")
        assertEquals(false, outdated(one(start = 15)), "re-timed")
        assertEquals(false, outdated(one(start = null)), "time cleared")
        val projected = planningData(listOf(task("a").reminding()), schedules = listOf(daily("a", from = MON)))
        assertEquals(false, outdated(projected), "projected from its rule")
        assertEquals(emptyList(), Reminders.outdated(listOf("h:2026-12-24"), quotaWeek(0, 1, 2)), "quota filled elsewhere")
        assertEquals(emptyList(), Reminders.outdated(listOf("something else"), one(10)))
    }

    @Test
    fun theAlarmListRoundTripsAsText() {
        val reminder = Reminders.upcoming(one(10), morning, UTC).single()
        assertEquals("a:2026-12-21|1797843000000", reminder.encode())
        assertEquals(reminder, Reminder.decodeOrNull(reminder.encode()))
        assertNull(Reminder.decodeOrNull("rubbish"))
        assertNull(Reminder.decodeOrNull("a:2026-12-21|x"))
    }
}
