package com.kyle.planner.planning

import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.data.TrashRef
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.QuickAddDraft
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY_MS = 86_400_000L

/** T-035, D69: deleting one day of a series, or a day and all later ones. The test clock is at 2026-12-24 10:00 UTC. */
class SeriesServiceTest {
    private val mon = LocalDate(2026, 12, 21)
    private val tue = LocalDate(2026, 12, 22)
    private val wed = LocalDate(2026, 12, 23)
    private val thu = LocalDate(2026, 12, 24)
    private val fri = LocalDate(2026, 12, 25)
    private val sat = LocalDate(2026, 12, 26)

    private class Device {
        val t = TestPlanner("d")
        val planner = t.planner
        val env = AppEnv(planner)
        val series get() = env.planning.series
        val days get() = env.planning.days
        private val store = PlanningStore(planner)

        suspend fun add(
            title: String,
            on: LocalDate,
            kind: ItemKind = ItemKind.TASK,
            repeat: RepeatDraft = RepeatDraft(RepeatKind.DAILY),
        ): Item = Commands.quickAdd(env, QuickAddDraft(title = title, kind = kind, repeat = repeat, start = "09:00"), on)

        suspend fun line(
            item: Item,
            date: LocalDate,
        ): DayLine? = days.day(date).lines.singleOrNull { it.item.id == item.id }

        suspend fun tick(
            item: Item,
            date: LocalDate,
        ) = days.setStatus(item.id, date, OccurrenceStatus.DONE)

        /** The days of `from` and the six after it that have a line of [item]. */
        suspend fun shown(
            item: Item,
            from: LocalDate,
        ): List<LocalDate> = (0..6).map { from.plus(it, DateTimeUnit.DAY) }.filter { line(item, it) != null }

        /** The deleted lines of [date] that "Show deleted" lists. */
        fun deleted(date: LocalDate) = store.loadDeleted(date, date).removed.map { it.date }

        fun all() = store.loadAll()

        suspend fun undo() = assertEquals(ReplayResult.DONE, planner.writer.undo())

        suspend fun redo() = assertEquals(ReplayResult.DONE, planner.writer.redo())
    }

    private fun device(block: suspend Device.() -> Unit) = runTest { Device().block() }

    @Test
    fun thisOneTakesOnlyThatDayAndNoRuleLinePutsItBack() =
        device {
            val item = add("Read", mon)
            assertTrue(series.removeOne(item.id, wed))

            assertNull(line(item, wed))
            assertEquals(listOf(mon, tue, thu, fri, sat, sat.plus(1, DateTimeUnit.DAY)), shown(item, mon))
            assertFalse(series.removeOne(item.id, wed))
            assertTrue(days.day(thu).missed.none { it.occurrence.date == wed })
            val data = all()
            assertEquals(Completion(done = 0, missed = 0, skipped = 0), Stats.completion(data, wed, wed, thu))
        }

    @Test
    fun aDeletedDayNeitherBreaksNorCountsInADayStreak() =
        device {
            val habit = add("Walk", mon, ItemKind.HABIT)
            tick(habit, mon)
            tick(habit, wed)
            series.removeOne(habit.id, tue)

            assertEquals(Streak(2, StreakUnit.DAYS), Stats.streak(all(), habit, thu))
        }

    @Test
    fun aDeletedDayLowersTheQuotaOfItsWeekOnlyWhenFewerDaysAreLeft() =
        device {
            val habit = add("Gym", mon, ItemKind.HABIT, RepeatDraft(RepeatKind.TIMES_PER_WEEK, n = "7"))
            val sun = sat.plus(1, DateTimeUnit.DAY)
            listOf(mon, tue, wed, thu, fri, sat).forEach { tick(habit, it) }
            series.removeOne(habit.id, sun)

            assertNull(line(habit, sun))
            assertEquals(Streak(1, StreakUnit.WEEKS), Stats.streak(all(), habit, thu))
        }

    @Test
    fun undoAndRedoOfThisOneOnAVirtualAndOnAStoredLineAreExact() =
        device {
            val item = add("Read", mon)
            tick(item, tue)
            val ticked = assertNotNull(line(item, tue)).occurrence

            series.removeOne(item.id, wed)
            undo()
            assertEquals(OccurrenceStatus.OPEN, line(item, wed)?.status)
            assertTrue(assertNotNull(line(item, wed)).isVirtual)
            redo()
            assertNull(line(item, wed))

            series.removeOne(item.id, tue)
            assertNull(line(item, tue))
            undo()
            assertEquals(ticked, line(item, tue)?.occurrence)
        }

    @Test
    fun undoOfATickOnAVirtualLineLeavesTheLineAndItCanThenBeDeleted() =
        device {
            val item = add("Read", mon)
            tick(item, wed)
            undo()
            assertNotNull(line(item, wed))

            series.removeOne(item.id, wed)
            assertNull(line(item, wed))
            undo()
            assertNotNull(line(item, wed))
            redo()
            assertNull(line(item, wed))
            series.restore(item.id, wed)
            assertNotNull(line(item, wed))
        }

    @Test
    fun thisOneIsRestoredWithItsTickWithinThirtyDaysAndNotAfter() =
        device {
            val item = add("Read", mon)
            tick(item, tue)
            val ticked = assertNotNull(line(item, tue)).occurrence
            series.removeOne(item.id, tue)
            series.removeOne(item.id, wed)

            t.clock.nowMs += 29 * DAY_MS
            assertEquals(listOf(tue), deleted(tue))
            assertTrue(series.restore(item.id, tue))
            assertEquals(ticked, line(item, tue)?.occurrence)

            t.clock.nowMs += DAY_MS
            assertEquals(emptyList(), deleted(wed))
            assertFalse(series.restore(item.id, wed))
            assertNull(line(item, wed))
        }

    @Test
    fun thisAndFollowingTakesTickedDaysEndsTheRepeatAndKeepsTheItemInPlan() =
        device {
            val item = add("Read", mon)
            listOf(tue, thu, fri).forEach { tick(item, it) }
            assertEquals(2, series.tickedFrom(item.id, wed))

            assertTrue(series.removeFollowing(item.id, wed))

            assertEquals(listOf(mon, tue), shown(item, mon))
            assertEquals(OccurrenceStatus.DONE, line(item, tue)?.status)
            assertEquals(emptyList(), days.day(sat.plus(30, DateTimeUnit.DAY)).lines)
            val backlog =
                env.planning.backlog
                    .observeBacklog()
                    .first()
            assertEquals(listOf(item.id), backlog.flatMap { it.entries }.map { it.item.id })
            assertEquals(listOf(wed), deleted(wed))
            assertEquals(emptyList(), deleted(thu))
        }

    @Test
    fun restoreOfThisAndFollowingResumesTheSeriesAndItsDaysAsTheyWere() =
        device {
            val item = add("Read", mon)
            tick(item, thu)
            val ticked = assertNotNull(line(item, thu)).occurrence
            series.removeOne(item.id, fri)
            val schedules = t.rows("schedule")

            series.removeFollowing(item.id, wed)
            assertTrue(series.restore(item.id, wed))

            assertEquals(schedules, t.rows("schedule"))
            assertEquals(ticked, line(item, thu)?.occurrence)
            assertTrue(assertNotNull(line(item, wed)).isVirtual)
            // deleted on its own before: it stays deleted, and can be restored by itself
            assertNull(line(item, fri))
            assertTrue(series.restore(item.id, fri))
            assertNotNull(line(item, fri))
        }

    @Test
    fun undoAndRedoOfThisAndFollowingReverseItExactly() =
        device {
            val item = add("Read", mon)
            tick(item, thu)
            val schedules = t.rows("schedule")
            val before = (0..6).map { line(item, mon.plus(it, DateTimeUnit.DAY))?.occurrence }

            series.removeFollowing(item.id, wed)
            undo()
            assertEquals(schedules, t.rows("schedule"))
            assertEquals(before, (0..6).map { line(item, mon.plus(it, DateTimeUnit.DAY))?.occurrence })
            redo()
            assertEquals(listOf(mon, tue), shown(item, mon))
        }

    @Test
    fun thisAndFollowingFromTheFirstDayIsRestorableToo() =
        device {
            val item = add("Read", mon)
            series.removeFollowing(item.id, mon)
            assertEquals(emptyList(), shown(item, mon))
            assertTrue(series.restore(item.id, mon))
            assertEquals(7, shown(item, mon).size)
        }

    @Test
    fun aRepeatSetAfterwardsShowsItsFirstDayAndKeepsTickedDaysDeleted() =
        device {
            val item = add("Read", mon)
            tick(item, fri)
            series.removeFollowing(item.id, thu)

            Commands.setRepeat(env, item.id, RepeatDraft(RepeatKind.DAILY), thu)

            assertNotNull(line(item, thu))
            assertNull(line(item, fri))
            assertNotNull(line(item, sat))
            // the series is not resumed over the new rule; the ticked day comes back by itself
            assertEquals(listOf(fri), deleted(fri))
            assertTrue(series.restore(item.id, fri))
            assertEquals(OccurrenceStatus.DONE, line(item, fri)?.status)
        }

    @Test
    fun movedLinesAreRefusedAndUndoMoveDoesNotBringBackADeletedOne() =
        device {
            val item = add("Once", mon, repeat = RepeatDraft(RepeatKind.WEEKDAYS, weekdays = setOf(mon.dayOfWeek)))
            assertIs<MoveResult.Moved>(days.moveToDate(item.id, mon, wed))

            assertFailsWith<IllegalStateException> { series.removeOne(item.id, mon) }
            assertFailsWith<IllegalStateException> { series.removeFollowing(item.id, mon) }
            assertTrue(series.removeOne(item.id, wed))
            assertFalse(days.undoMove(item.id, mon))
            assertNull(line(item, wed))

            series.restore(item.id, wed)
            assertTrue(days.undoMove(item.id, mon))
            assertNull(line(item, wed))
            assertEquals(OccurrenceStatus.OPEN, line(item, mon)?.status)
        }

    @Test
    fun aLineMovedOntoADeletedDayShowsAndUndoMoveDeletesTheDayAgain() =
        device {
            val item = add("Read", mon)
            tick(item, wed)
            series.removeOne(item.id, wed)
            assertIs<MoveResult.Moved>(days.moveToDate(item.id, tue, wed))
            assertNotNull(line(item, wed))

            assertTrue(days.undoMove(item.id, tue))

            assertNull(line(item, wed))
            assertTrue(series.restore(item.id, wed))
            assertEquals(OccurrenceStatus.DONE, line(item, wed)?.status)
        }

    @Test
    fun copyDayAndWeekLeaveADeletedDayAloneAndCopyOfOneItemPutsItBack() =
        device {
            val item = add("Read", mon)
            val next = mon.plus(7, DateTimeUnit.DAY)
            series.removeOne(item.id, wed)
            series.removeOne(item.id, next)

            env.planning.copy.copyDay(mon, wed)
            env.planning.copy.copyWeek(mon, next)
            assertNull(line(item, wed))
            assertNull(line(item, next))

            env.planning.backlog.addToDay(item.id, wed)
            assertNotNull(line(item, wed))
            assertEquals(emptyList(), deleted(wed))
        }

    @Test
    fun theRunningTimerOfADeletedLineStopsAndTheLoggedTimeStays() =
        device {
            val item = add("Read", mon)
            days.startTimer(item.id, thu)
            t.clock.nowMs += 5 * 60_000L
            series.removeOne(item.id, thu)

            val entries = all().timeEntries
            assertEquals(1, entries.size)
            assertNotNull(entries.single().endedAt)

            days.startTimer(item.id, sat)
            series.removeFollowing(item.id, fri)
            assertTrue(all().timeEntries.none { it.running })
        }

    @Test
    fun theTrashAndItsPurgeTakeTheDeletedDaysAndTheirMarksWithTheItem() =
        device {
            val item = add("Read", mon)
            series.removeOne(item.id, wed)
            series.removeFollowing(item.id, fri)
            planner.items.delete(item.id)
            assertEquals(emptyList(), deleted(wed))

            planner.trash.restore(TrashRef(item.id))
            assertNull(line(item, wed))
            assertEquals(listOf(wed), deleted(wed))

            planner.items.delete(item.id)
            t.clock.nowMs += 31 * DAY_MS
            planner.trash.purge()
            assertEquals(emptyList(), t.rows("occurrence"))
            assertTrue(t.rows("field_clock").none { row -> row.any { it?.startsWith(item.id + ":") == true } })
        }

    @Test
    fun aDeletedDayKeepsItsTimeAndPushedStateThroughRestore() =
        device {
            val item = add("Read", mon)
            days.moveToDate(item.id, mon, tue)
            val start = LocalTime(9, 0)
            tick(item, wed)
            series.removeOne(item.id, wed)
            series.restore(item.id, wed)

            assertEquals(start, line(item, wed)?.start)
        }
}
