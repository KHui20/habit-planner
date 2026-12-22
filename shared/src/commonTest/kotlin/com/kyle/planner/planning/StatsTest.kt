package com.kyle.planner.planning

import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StatsTest {
    private fun day(n: Int) = MON.plus(n, DateTimeUnit.DAY)

    @Test
    fun completionCountsDoneMissedAndSkippedAndNeverJudgesToday() {
        val items = listOf(task("a"), task("b"), task("c"), task("d"), task("e"))
        val data =
            planningData(
                items,
                listOf(
                    line("a", MON, status = OccurrenceStatus.DONE),
                    line("b", MON),
                    line("c", MON, status = OccurrenceStatus.SKIPPED),
                    line("d", day(1)),
                    line("e", day(1), status = OccurrenceStatus.DONE),
                ),
            )
        val c = Stats.completion(data, MON, day(1), today = day(1))
        // Monday: a done, b missed (open on a past day), c skipped. Tuesday is today: d is not judged, e is done.
        assertEquals(Completion(done = 2, missed = 1, skipped = 1), c)
        assertEquals(67, c.percent)
    }

    @Test
    fun skippedDaysAreNotJudgedAndPercentIsNullWhenNothingWasJudged() {
        assertNull(Completion(0, 0, 3).percent)
        assertEquals(50, Completion(1, 1, 0).percent)
        assertEquals(33, Completion(1, 2, 0).percent)
    }

    @Test
    fun subtasksCountOnlyThroughTheirParent() {
        val items = listOf(task("p"), task("s", parentId = "p"))
        val data = planningData(items, listOf(line("p", MON, status = OccurrenceStatus.DONE), line("s", MON)))
        assertEquals(Completion(1, 0, 0), Stats.completion(data, MON, MON, day(3)))
    }

    @Test
    fun timesPerWeekHabitsAreNotJudgedDayByDay() {
        val data =
            planningData(
                listOf(habit("h")),
                emptyList(),
                schedules = listOf(daily("h", rule = Recurrence.TimesPerWeek(3))),
            )
        assertEquals(Completion(0, 0, 0), Stats.completion(data, MON, day(3), day(5)))
    }

    @Test
    fun dayStreakCountsBackFromTodayAndSkippedDaysDoNotBreakIt() {
        val today = day(3)
        val data =
            planningData(
                listOf(habit("h")),
                listOf(
                    line("h", day(0), status = OccurrenceStatus.DONE),
                    line("h", day(1), status = OccurrenceStatus.SKIPPED),
                    line("h", day(2), status = OccurrenceStatus.DONE),
                    // today is still open: it neither counts nor breaks the streak
                    line("h", day(3)),
                ),
                schedules = listOf(daily("h", from = MON)),
            )
        assertEquals(Streak(2, StreakUnit.DAYS), Stats.streak(data, habit("h"), today))
    }

    @Test
    fun anOpenPastDayBreaksTheStreak() {
        val data =
            planningData(
                listOf(habit("h")),
                listOf(line("h", day(0), status = OccurrenceStatus.DONE), line("h", day(2), status = OccurrenceStatus.DONE)),
                schedules = listOf(daily("h", from = MON)),
            )
        // day 1 is an open (virtual) past day, so only day 2 and today's done line count.
        assertEquals(1, Stats.streak(data, habit("h"), day(2)).count)
    }

    @Test
    fun quotaHabitsStreakInWeeksAndTheCurrentWeekMayBeInProgress() {
        val lastMon = MON.plus(-7, DateTimeUnit.DAY)
        val done = { d: kotlinx.datetime.LocalDate -> line("h", d, status = OccurrenceStatus.DONE) }
        val data =
            planningData(
                listOf(habit("h")),
                listOf(done(lastMon), done(lastMon.plus(2, DateTimeUnit.DAY)), done(MON)),
                schedules = listOf(daily("h", from = lastMon, rule = Recurrence.TimesPerWeek(2))),
            )
        // Last week met the quota of 2; this week has 1 so far but is not over yet.
        assertEquals(Streak(1, StreakUnit.WEEKS), Stats.streak(data, habit("h"), day(1)))
        assertEquals(1, Stats.doneInWeek(data, "h", day(1)))
    }

    @Test
    fun timeIsSummedPerDayAndPerItemFromTheOccurrenceTheEntryBelongsTo() {
        val start = kotlin.time.Instant.fromEpochMilliseconds(1_798_106_400_000L)
        val entries =
            listOf(
                com.kyle.planner.domain
                    .TimeEntry("e1", "a:$MON", start, start + kotlin.time.Duration.parse("30m")),
                com.kyle.planner.domain
                    .TimeEntry("e2", "a:${day(1)}", start, start + kotlin.time.Duration.parse("15m")),
                com.kyle.planner.domain
                    .TimeEntry("e3", "b:$MON", start, start + kotlin.time.Duration.parse("5m")),
            )
        val data = planningData(listOf(task("a"), task("b")), emptyList(), entries = entries)
        assertEquals(mapOf(MON to 35L, day(1) to 15L), TimeStats.minutesByDay(data, MON, day(1), start))
        assertEquals(mapOf("a" to 45L, "b" to 5L), TimeStats.minutesByItem(data, MON, day(1), start))
    }
}
