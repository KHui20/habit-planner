@file:Suppress("MaxLineLength", "LongMethod", "MagicNumber", "TooManyFunctions", "ForEachOnRange", "SpreadOperator")

package com.kyle.planner.planning

import com.kyle.planner.data.TestClock
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportProject
import com.kyle.planner.importing.ImportTask
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/** 2027-03-01 is a Monday; the clock starts there at 00:30 UTC. */
private val MON = LocalDate(2027, 3, 1)

private fun day(offset: Int) = MON.plus(offset, DateTimeUnit.DAY)

private class AlarmBox :
    AlarmPort,
    ReminderRegistry {
    val pending = mutableMapOf<String, Reminder>()
    private var saved = emptyList<Reminder>()

    override fun set(reminder: Reminder) {
        pending[reminder.key] = reminder
    }

    override fun cancel(key: String) {
        pending.remove(key)
    }

    override fun setTopUp(at: Instant) = Unit

    override fun cancelTopUp() = Unit

    override fun load() = saved

    override fun save(reminders: List<Reminder>) {
        saved = reminders
    }
}

private class Screen(
    vararg keys: String,
) : ShownReminders {
    val shown = keys.toMutableList()

    override fun keys() = shown.toList()

    override fun dismiss(key: String) {
        shown.remove(key)
    }
}

/** Tester (T-023 round 2): the weekly quota (D60) and notifications that go with their line (D61), path by path. */
class TesterReminderQuietTest {
    private val t = TestPlanner("a", TestClock(Instant.parse("2027-03-01T00:30:00Z").toEpochMilliseconds()))
    private val planner = t.planner
    private val planning = Planning(planner)
    private val env = AppEnv(planner)
    private val alarms = AlarmBox()

    private suspend fun habit(
        id: String,
        rule: Recurrence,
        kind: ItemKind = ItemKind.HABIT,
        start: LocalTime = LocalTime(9, 0),
        before: Int = 0,
        from: LocalDate = MON,
    ) {
        planner.items.create(
            Item(id, kind, id, sortKey = id, defaultStartTime = start, defaultMinutes = 30, reminderMinutesBefore = before),
        )
        planner.schedules.create(Schedule("s-$id", id, rule, from))
    }

    private suspend fun tick(
        id: String,
        offset: Int,
        status: OccurrenceStatus = OccurrenceStatus.DONE,
    ) = planning.days.setStatus(id, day(offset), status)

    /** The days (offsets from the Monday) among the first two weeks that have an alarm. */
    private suspend fun rings(id: String): List<Int> {
        planning.reminders.reschedule(alarms, alarms)
        return (0..13).filter { "$id:${day(it)}" in alarms.pending }
    }

    private val all = (0..13).toList()

    @Test
    fun aMetQuotaSilencesTheRestOfItsMondayWeekOnly(): Unit =
        runBlocking {
            habit("h", Recurrence.TimesPerWeek(2))
            assertEquals(all, rings("h"))
            tick("h", 1)
            assertEquals(all - 1, rings("h"), "one tick of two")
            tick("h", 2)
            assertEquals((7..13).toList(), rings("h"), "met: the whole of this week is quiet, the next is not")
            tick("h", 2, OccurrenceStatus.OPEN)
            assertEquals(all - 1, rings("h"), "unticking brings them back")
            tick("h", 3, OccurrenceStatus.SKIPPED)
            assertEquals(all - listOf(1, 3), rings("h"), "a skip is not a tick")
            tick("h", 13)
            tick("h", 7)
            assertEquals(listOf(0, 2, 4, 5, 6), rings("h"), "next week's ticks silence next week only")
            tick("h", 6)
            assertEquals(emptyList(), rings("h"), "Sunday belongs to the week that began the Monday before")
        }

    @Test
    fun ticksOfLastWeekDoNotCountAndNothingButTicksCounts(): Unit =
        runBlocking {
            habit("h", Recurrence.TimesPerWeek(1), from = day(-7))
            tick("h", -1)
            assertEquals(all, rings("h"))
            planning.timeLog.logTime("h", day(0), 500)
            planning.days.startTimer("h", day(1))
            assertEquals(all, rings("h"), "logged time and a running timer tick nothing (A15)")
        }

    @Test
    fun otherRulesNeverGoQuietAndAChangedRuleTakesEffect(): Unit =
        runBlocking {
            habit("d", Recurrence.Daily)
            habit("h", Recurrence.TimesPerWeek(3))
            (0..2).forEach {
                tick("d", it)
                tick("h", it)
            }
            assertEquals((3..13).toList(), rings("d"))
            assertEquals((7..13).toList(), rings("h"))
            planner.schedules.update("s-h") { it.copy(rule = Recurrence.TimesPerWeek(4)) }
            assertEquals((3..13).toList(), rings("h"), "a larger quota is not yet met")
            planner.schedules.update("s-h") { it.copy(rule = Recurrence.TimesPerWeek(1)) }
            assertEquals((7..13).toList(), rings("h"))
            planner.schedules.update("s-h") { it.copy(rule = Recurrence.Daily) }
            assertEquals((3..13).toList(), rings("h"), "no quota any more")
        }

    @Test
    fun theQuotaIsThatOfTheLogicalDayPastMidnightAndForPushedLines(): Unit =
        runBlocking {
            planner.settings.update { it.copy(dayStart = LocalTime(2, 0)) }
            // the Sunday line of 01:00 rings on Monday morning and is still last week's
            habit("night", Recurrence.TimesPerWeek(1), start = LocalTime(1, 0))
            // next Monday's 00:00 line reminds a day ahead, on this week's Sunday: it is next week's line
            habit("early", Recurrence.TimesPerWeek(1), start = LocalTime(3, 0), before = 1440)
            tick("night", 0)
            tick("early", 0)
            assertEquals((7..13).toList(), rings("night"))
            assertEquals((7..13).toList(), rings("early"))
            assertEquals(
                "2027-03-09T01:00:00Z",
                alarms.pending
                    .getValue("night:${day(7)}")
                    .fireAt
                    .toString(),
            )
            assertEquals(
                "2027-03-07T03:00:00Z",
                alarms.pending
                    .getValue("early:${day(7)}")
                    .fireAt
                    .toString(),
            )
        }

    @Test
    fun anAlarmThatFiresAfterTheQuotaWasMetShowsNothing(): Unit =
        runBlocking {
            habit("h", Recurrence.TimesPerWeek(1))
            rings("h")
            val thursday = alarms.pending.getValue("h:${day(3)}")
            tick("h", 0)
            t.clock.nowMs = thursday.fireAt.toEpochMilliseconds()
            assertNull(planning.reminders.notice("h", day(3), thursday.fireAt), "the alarm was not yet cancelled")
            tick("h", 0, OccurrenceStatus.OPEN)
            assertNotNull(planning.reminders.notice("h", day(3), thursday.fireAt))
        }

    private fun imported(done: Boolean) = ImportFile(listOf(ImportProject("P", "p", tasks = listOf(ImportTask("T", "task", done = done)))))

    private suspend fun importedTask(): String {
        planning.importer.apply(imported(false))
        val id =
            planner.items
                .observeAll()
                .first()
                .single()
                .id
        planner.items.update(id) { it.copy(reminderMinutesBefore = 0, defaultStartTime = LocalTime(9, 0)) }
        return id
    }

    /** D47: an import never ticks a day of a repeating task, so it cannot fill a quota either. */
    @Test
    fun anImportDoesNotFillTheQuotaOfARepeatingTask(): Unit =
        runBlocking {
            val id = importedTask()
            planner.schedules.create(Schedule("s", id, Recurrence.TimesPerWeek(1), MON))
            planning.days.setStatus(id, day(0), OccurrenceStatus.OPEN)
            planning.importer.apply(imported(true))
            assertEquals(all, rings(id))
        }

    @Test
    fun anImportTickTakesTheNotificationAway(): Unit =
        runBlocking {
            val id = importedTask()
            planning.backlog.addToDay(id, day(0), LocalTime(9, 0), 30)
            val screen = Screen(key(id))
            assertEquals(listOf(key(id)), left(screen))
            planning.importer.apply(imported(true))
            assertEquals(emptyList(), left(screen))
        }

    // ------------------------------------------------ D61 ------------------------------------------------------------

    private fun key(
        id: String,
        offset: Int = 0,
    ) = "$id:${day(offset)}"

    private suspend fun left(screen: Screen): List<String> {
        planning.reminders.dismissOutdated(screen)
        return screen.shown
    }

    @Test
    fun everyWayOfTickingSkippingMovingOrDeletingTakesTheNotificationAway(): Unit =
        runBlocking {
            val ids = listOf("tick", "skip", "snooze", "drag", "remove", "adhoc", "gone", "parent", "inproject", "unrepeated")
            planner.projects.create(Project("p", "p", sortKey = "p"))
            ids.filter { it != "adhoc" && it != "inproject" && it != "snooze" && it != "drag" }.forEach { habit(it, Recurrence.Daily) }
            listOf("adhoc", "snooze", "drag").forEach {
                planner.items.create(Item(it, ItemKind.TASK, it, sortKey = it, reminderMinutesBefore = 0))
                planning.backlog.addToDay(it, day(0), LocalTime(10, 0), 30)
            }
            planner.items.create(Item("inproject", ItemKind.TASK, "x", projectId = "p", sortKey = "y", reminderMinutesBefore = 0))
            planning.backlog.addToDay("inproject", day(0), LocalTime(11, 0), 30)
            planner.items.create(Item("child", ItemKind.TASK, "c", parentId = "parent", sortKey = "c", reminderMinutesBefore = 0))
            planning.backlog.addToDay("child", day(0), LocalTime(12, 0), 30)
            val screen = Screen(*(ids + "child").map { key(it) }.toTypedArray())
            val before = screen.shown.toList()
            assertEquals(before, left(screen), "all of them are open lines")

            tick("tick", 0)
            tick("skip", 0, OccurrenceStatus.SKIPPED)
            planning.days.moveToTomorrow("snooze", day(0))
            planning.calendar.drop("drag", day(0), day(2), LocalTime(8, 0), 30)
            planning.backlog.removeFromDay("remove", day(0))
            planning.backlog.removeFromDay("adhoc", day(0))
            planner.items.delete("gone")
            planner.items.delete("parent")
            planner.projects.delete("p")
            Commands.setRepeat(env, "unrepeated", RepeatDraft(RepeatKind.NONE), day(0))
            assertEquals(emptyList(), left(screen))
        }

    @Test
    fun undoMoveTakesAwayTheNotificationOfTheLineItRemoves(): Unit =
        runBlocking {
            planner.items.create(Item("a", ItemKind.TASK, "a", sortKey = "a", reminderMinutesBefore = 0))
            planning.backlog.addToDay("a", day(0), LocalTime(10, 0), 30)
            planning.days.moveToTomorrow("a", day(0))
            val screen = Screen(key("a", 1))
            assertEquals(listOf(key("a", 1)), left(screen))
            planning.days.undoMove("a", day(0))
            assertEquals(emptyList(), left(screen))
        }

    @Test
    fun nothingElseTakesANotificationAway(): Unit =
        runBlocking {
            habit("h", Recurrence.TimesPerWeek(1))
            habit("other", Recurrence.Daily)
            planner.items.create(Item("a", ItemKind.TASK, "a", sortKey = "a", reminderMinutesBefore = 0))
            planning.backlog.addToDay("a", day(0), LocalTime(9, 0), 60)
            planning.backlog.addToDay("other", day(0), LocalTime(10, 0), 60)
            val kept = listOf(key("h"), key("h", 1), key("a"), "ranker_group", "", "a:not-a-day", ":${day(0)}")
            val screen = Screen(*kept.toTypedArray())
            tick("h", 2)
            assertEquals(kept, left(screen), "the quota filled elsewhere")
            planning.timeline.setTimeFrame("a", day(0), LocalTime(15, 0), 60)
            planning.calendar.drop("a", day(0), day(0), LocalTime(16, 0), 60)
            planning.timeline.resize("a", day(0), 500)
            planner.items.update("a") { it.copy(reminderMinutesBefore = null, title = "renamed") }
            planner.items.update("h") { it.copy(defaultStartTime = null) }
            planner.settings.update { it.copy(dayStart = LocalTime(4, 0), timeZoneId = "Asia/Kathmandu") }
            planning.days.startTimer("a", day(0))
            planning.timeLog.logTime("h", day(0), 90)
            planning.copy.copyDay(day(0), day(3))
            planner.items.delete("other")
            tick("h", 2, OccurrenceStatus.OPEN)
            t.clock.nowMs += 40L * 86_400_000
            planner.trash.purge()
            Commands.setRepeat(env, "h", RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "3"), day(0))
            assertEquals(kept, left(screen))
        }

    @Test
    fun aTickWhileTheAppWasClosedIsCaughtByTheNextServiceAndOnlyThatLine(): Unit =
        runBlocking {
            habit("h", Recurrence.Daily)
            tick("h", 1)
            // far apart in time: what is on screen spans the dates the lines are read for
            val screen = Screen(key("h", -0), key("h", 1), key("h", 300))
            Planning(planner).reminders.dismissOutdated(screen)
            assertEquals(listOf(key("h"), key("h", 300)), screen.shown)
        }
}
