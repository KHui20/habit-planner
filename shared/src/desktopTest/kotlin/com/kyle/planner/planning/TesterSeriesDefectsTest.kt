@file:Suppress("FunctionNaming", "MaxLineLength")

package com.kyle.planner.planning

import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.setDone
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val THU = LocalDate(2026, 12, 24)

private fun day(offset: Int) = THU.plus(offset, DateTimeUnit.DAY)

/** Tester (T-035, T-036): sequences found to lose or bring back days. Each asserts what the criteria ask for. */
class TesterSeriesDefectsTest {
    private val t = TestPlanner("d")
    private val env = AppEnv(t.planner)
    private val planning = env.planning
    private val writer = env.planner.writer
    private val id = "s"

    private suspend fun daily(parent: String? = null) {
        parent?.let { env.planner.items.create(Item(it, ItemKind.TASK, "Parent", sortKey = "0")) }
        env.planner.items.create(
            Item(id, ItemKind.TASK, "Series", parentId = parent, defaultStartTime = LocalTime(9, 0), defaultMinutes = 30, sortKey = "a"),
        )
        env.planner.schedules.create(Schedule("sch", id, Recurrence.Daily, day(-10)))
        writer.history.clear()
    }

    private suspend fun line(offset: Int) =
        planning.days
            .day(day(offset))
            .lines
            .singleOrNull { it.item.id == id }

    private suspend fun days(offsets: IntRange) = offsets.filter { line(it) != null }

    private suspend fun undo() {
        t.clock.nowMs += 1_000
        assertEquals(ReplayResult.DONE, writer.undo())
    }

    private suspend fun removeOne(offset: Int) {
        t.clock.nowMs += 1_000
        assertEquals(true, planning.series.removeOne(id, day(offset)))
    }

    private suspend fun removeFollowing(offset: Int) {
        t.clock.nowMs += 1_000
        assertEquals(true, planning.series.removeFollowing(id, day(offset)))
    }

    private suspend fun restore(offset: Int) {
        t.clock.nowMs += 1_000
        assertEquals(true, planning.series.restore(id, day(offset)))
    }

    @Test
    fun undoOfALaterDeleteLeavesRestoreOfThisAndFollowingAbleToResumeTheRepeat() =
        runBlocking {
            daily()
            removeFollowing(0)
            restore(0)
            removeOne(0)
            undo() // the "this one"
            undo() // the Restore: the screen is as it was right after "this and following"
            assertEquals(emptyList(), days(0..5))

            restore(0)
            assertEquals((0..5).toList(), days(0..5), "Restore must resume the repeat")
        }

    @Test
    fun undoOfALaterDeleteKeepsTheDaysThatGoWithAnEarlierOne() =
        runBlocking {
            daily()
            planning.days.setStatus(id, day(3), OccurrenceStatus.DONE)
            removeFollowing(0)
            restore(0)
            removeOne(3)
            undo()
            undo()
            assertNull(line(3))

            restore(0)
            assertEquals(OccurrenceStatus.DONE, line(3)?.status, "the ticked day comes back with its series")
        }

    @Test
    fun untickingARepeatingSubtaskDoesNotBringADeletedDayBack() =
        runBlocking {
            daily(parent = "p")
            planning.days.setStatus(id, day(-2), OccurrenceStatus.DONE)
            planning.days.setStatus(id, day(-1), OccurrenceStatus.DONE)
            removeOne(-2)

            // the subtask's "Done" box on the parent's page, unticked
            setDone(env, assertNotNull(env.planner.items.get(id)), THU, false)

            assertEquals(OccurrenceStatus.OPEN, line(-1)?.status)
            assertNull(line(-2), "the deleted day must stay deleted")
        }

    @Test
    fun untickingASubtaskDoesNotBringBackDaysTakenByThisAndFollowing() =
        runBlocking {
            daily(parent = "p")
            planning.days.setStatus(id, day(-2), OccurrenceStatus.DONE)
            planning.days.setStatus(id, day(0), OccurrenceStatus.DONE)
            planning.days.setStatus(id, day(3), OccurrenceStatus.DONE)
            removeFollowing(0)

            setDone(env, assertNotNull(env.planner.items.get(id)), THU, false)

            assertEquals(emptyList(), days(0..5), "deleted days must stay deleted")
            restore(0)
            assertEquals(OccurrenceStatus.DONE, line(3)?.status, "Restore must still give the days as they were")
        }

    @Test
    fun restoringTwoThisAndFollowingDeletesInEitherOrderEndsWithTheRepeatRunning() =
        runBlocking {
            daily()
            removeFollowing(7)
            removeFollowing(3)

            restore(7)
            restore(3)

            assertEquals((3..12).toList(), days(3..12), "both deletes were restored, the repeat must run again")
        }

    @Test
    fun aDayRestoredAfterTheRepeatWasCutEarlierStillHasItsOwnName() =
        runBlocking {
            daily()
            removeOne(5)
            planning.seriesEdits.change(id, day(6), SeriesScope.THIS_AND_FOLLOWING, SeriesValues(title = "Later name"))
            removeFollowing(2)

            restore(5)

            assertEquals("Series", line(5)?.item?.title, "day +5 never had the name of the days from +6")
        }

    // ---------------- round 2 ----------------

    private suspend fun add(offset: Int) {
        t.clock.nowMs += 1_000
        assertNotNull(planning.backlog.addToDay(id, day(offset)))
    }

    private suspend fun move(
        from: Int,
        to: Int,
    ) {
        t.clock.nowMs += 1_000
        val result = planning.days.moveToDate(id, day(from), day(to))
        assertTrue(result is MoveResult.Moved, result.toString())
    }

    private suspend fun undoMove(from: Int) {
        t.clock.nowMs += 1_000
        assertTrue(planning.days.undoMove(id, day(from)))
    }

    @Test
    fun aLaterDeleteStillRestoresTheRepeatAfterTheEarlierOnesDayWasAddedAgain() =
        runBlocking {
            daily()
            removeFollowing(3)
            removeFollowing(0)
            add(0) // what the app says to do to tick a subtask deleted from today

            restore(3)

            assertEquals(listOf(0, 3, 4, 5, 6), days(0..6), "the repeat deleted from +3 must resume from +3")
        }

    @Test
    fun undoMoveOfALineMovedPastTheEndDoesNotSkipTheDayOfTheRestoredRepeat() =
        runBlocking {
            daily()
            removeFollowing(1)
            move(0, 3)
            restore(1)

            undoMove(0)

            assertEquals(OccurrenceStatus.OPEN, line(3)?.status, "nobody skipped day +3")
        }

    @Test
    fun aDayDeletedOnItsOwnStaysDeletedAfterAMoveOntoItWasUndone() =
        runBlocking {
            daily()
            removeOne(3)
            move(-2, 3)
            removeFollowing(1)
            add(3)
            undoMove(-2)
            assertNull(line(3))

            restore(1)

            assertNull(line(3), "day +3 was deleted on its own, before")
        }
}
