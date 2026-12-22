package com.kyle.planner.planning

import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.TimeEntry
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private fun day(offset: Int) = MON.plus(offset, DateTimeUnit.DAY)

private val DONE = OccurrenceStatus.DONE
private val OPEN = OccurrenceStatus.OPEN
private val SKIPPED = OccurrenceStatus.SKIPPED
private val MOVED = OccurrenceStatus.MOVED

/** Tester (T-020): completion %, streaks, quota and logged minutes (behaviour-rules sections 2 and 8; D12). */
class TesterStatsTest {
    @Test
    fun percentIsDoneOverDoneAndMissedRoundedHalfUp() {
        for (done in 0..60) {
            for (missed in 0..60) {
                val judged = done + missed
                val expected = if (judged == 0) null else kotlin.math.floor(done * 100.0 / judged + 0.5).toInt()
                assertEquals(expected, Completion(done, missed, skipped = 7).percent, "$done/$judged")
            }
        }
    }

    @Test
    fun todayIsNeverJudgedAsMissedSkippedAndMovedAreNotJudgedAndSubItemsAreLeftOut() {
        val items = listOf(task("done"), task("missed"), task("skip"), task("moved"), task("child", parentId = "done"), task("open"))
        val lines =
            listOf(
                line("done", day(0), status = DONE),
                line("missed", day(0)),
                line("skip", day(0), status = SKIPPED),
                line("moved", day(0), status = MOVED, movedTo = day(5)),
                line("child", day(0), status = DONE),
                line("open", day(2)),
            )
        val data = planningData(items, lines)
        val onWednesday = Stats.completion(data, day(0), day(6), today = day(2))
        assertEquals(Completion(done = 1, missed = 1, skipped = 1), onWednesday)
        assertEquals(50, onWednesday.percent)
        // the next day the open line of Wednesday has become a miss
        assertEquals(2, Stats.completion(data, day(0), day(6), today = day(3)).missed)
        // a sub-item whose parent is gone counts as a top-level line (D18)
        val orphan = planningData(listOf(task("child", parentId = "nobody")), listOf(line("child", day(0))))
        assertEquals(1, Stats.completion(orphan, day(0), day(0), today = day(1)).missed)
    }

    @Test
    fun anEmptyDayAndAnEmptyWeekHaveNoPercentageAndNoMinutes() {
        val data = planningData(emptyList())
        assertNull(Stats.completion(data, day(0), day(6), day(3)).percent)
        val minutes = TimeStats.minutesByDay(data, day(0), day(6), Instant.fromEpochSeconds(0))
        assertEquals((0..6).map(::day), minutes.keys.toList())
        assertEquals(0L, minutes.values.sum())
        assertEquals(emptyMap(), TimeStats.minutesByItem(data, day(0), day(6), Instant.fromEpochSeconds(0)))
    }

    /** Reference for a daily habit, from section 8: count DONE back from today; skipped is neutral; an open past day ends it. */
    private fun referenceStreak(statuses: List<OccurrenceStatus?>): Int {
        var count = 0
        val newestFirst = statuses.reversed()
        for ((age, status) in newestFirst.withIndex()) {
            val effective = status ?: OPEN
            if (effective == DONE) count++
            if (effective == OPEN && age > 0) break
        }
        return count
    }

    @Test
    fun dailyStreaksMatchTheReferenceForRandomHistories() {
        val h = habit("h")
        repeat(2_000) { n ->
            val random = Random(n)
            val length = random.nextInt(1, 30)
            // null = no stored row: a scheduled day nobody touched is open
            val statuses = List(length) { listOf(DONE, DONE, DONE, SKIPPED, OPEN, null).random(random) }
            val lines = statuses.mapIndexedNotNull { i, status -> status?.let { line("h", day(i), status = it) } }
            val data = planningData(listOf(h), lines, listOf(daily("h", from = day(0))))
            assertEquals(Streak(referenceStreak(statuses), StreakUnit.DAYS), Stats.streak(data, h, day(length - 1)), "seed $n $statuses")
        }
    }

    @Test
    fun daysOffAWeekdayRuleDoNotBreakTheStreak() {
        val h = habit("h")
        val rule = Recurrence.Weekdays(setOf(MON.dayOfWeek, day(2).dayOfWeek))
        val lines = listOf(day(0), day(2), day(7), day(9)).map { line("h", it, status = DONE) }
        val data = planningData(listOf(h), lines, listOf(daily("h", from = day(0), rule = rule)))
        assertEquals(Streak(4, StreakUnit.DAYS), Stats.streak(data, h, day(10)))
        assertEquals(Streak(0, StreakUnit.DAYS), Stats.streak(data, h, day(15)), "Monday day 14 was missed")
    }

    @Test
    fun aQuotaStreakCountsWholeWeeksAndTheRunningWeekCannotBreakIt() {
        val h = habit("q")
        val schedule = daily("q", from = day(0), rule = Recurrence.TimesPerWeek(2))
        // week 0 met, week 1 met, week 2 missed (one tick), week 3 met, week 4 (running) not met yet
        val done = listOf(0, 1, 9, 13, 16, 21, 22, 29).map { line("q", day(it), status = DONE) }
        val data = planningData(listOf(h), done, listOf(schedule))
        assertEquals(Streak(1, StreakUnit.WEEKS), Stats.streak(data, h, day(30)))
        assertEquals(Streak(2, StreakUnit.WEEKS), Stats.streak(data, h, day(13)))
        assertEquals(Streak(2, StreakUnit.WEEKS), Stats.streak(data, h, day(20)), "week 2 is still running: weeks 0 and 1 stand")
        // a quota line is not judged per day
        assertNull(Stats.completion(data.copy(occurrences = emptyList()), day(0), day(6), day(30)).percent)
    }

    @Test
    fun streaksAreOnlyOfferedForLiveHabits() {
        val data = planningData(listOf(habit("h"), task("t"), habit("old").copy(archived = true)))
        assertEquals(listOf("h"), Stats.streakItems(data).map { it.id })
    }

    @Test
    fun minutesFollowTheOccurrenceDayNotTheClockOfTheEntry() {
        val start = Instant.parse("2026-12-21T23:59:00Z")

        fun entry(
            id: String,
            item: String,
            date: LocalDate,
            seconds: Int,
        ) = TimeEntry(id, OccurrenceId.of(item, date), start, start + seconds.seconds)
        val data =
            planningData(
                listOf(task("a"), task("b", kind = ItemKind.TASK)),
                entries =
                    listOf(
                        entry("1", "a", day(0), 90),
                        entry("2", "a", day(0), 90),
                        entry("3", "b", day(1), 600),
                        // running since 23:59 on the Monday line: still Monday's, however late it gets
                        TimeEntry("4", OccurrenceId.of("b", day(0)), start),
                        // outside the window
                        entry("5", "a", day(9), 600),
                    ),
            )
        val now = start + 10.minutes
        assertEquals(mapOf(day(0) to 13L, day(1) to 10L), TimeStats.minutesByDay(data, day(0), day(1), now))
        assertEquals(mapOf("a" to 3L, "b" to 20L), TimeStats.minutesByItem(data, day(0), day(1), now))
    }

    @Test
    fun parentShowsKOfNAndNeverCompletesItself() {
        val items = listOf(task("p"), task("c1", parentId = "p"), task("c2", parentId = "p"), task("c3", parentId = "p"))
        val data = planningData(items, listOf(line("p", day(0)), line("c1", day(0), status = DONE), line("c2", day(3), status = DONE)))
        assertEquals(Progress(2, 3), DayPlanner.progress(data, items[0], day(0)), "a task done on any day counts")
        val plan = DayPlanner.plan(data, day(0), day(0), Instant.fromEpochSeconds(0))
        assertEquals(OPEN, plan.lines.first { it.item.id == "p" }.status)
        assertNull(DayPlanner.progress(data, items[1], day(0)))
    }

    @Test
    fun todayListsMissedTasksOnlyNeverRecurringMisses() {
        val items = listOf(task("old"), habit("h"), task("moved"), task("skipped"), task("today"))
        val lines =
            listOf(
                line("old", day(0)),
                line("h", day(0)),
                line("moved", day(0), status = MOVED, movedTo = day(4)),
                line("skipped", day(0), status = SKIPPED),
                line("today", day(2)),
            )
        val data = planningData(items, lines, listOf(daily("h", from = day(0))))
        val today = DayPlanner.plan(data, day(2), today = day(2), Instant.fromEpochSeconds(0))
        assertEquals(listOf("old"), today.missed.map { it.item.id })
        // nothing rolls over (D3): the old task is not one of today's lines
        assertEquals(listOf("h", "today"), today.lines.map { it.item.id }.sorted())
        // the recurring miss shows on its own day
        val monday = DayPlanner.plan(data, day(0), today = day(2), Instant.fromEpochSeconds(0))
        assertEquals(true, monday.lines.first { it.item.id == "h" }.missed)
        assertEquals(emptyList(), monday.missed)
    }
}
