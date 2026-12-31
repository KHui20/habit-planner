package com.kyle.planner.planning

import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY_MS = 86_400_000L
private val START = LocalDate(2026, 12, 24)

private fun day(offset: Int) = START.plus(offset, DateTimeUnit.DAY)

/** T-035: Restore, Undo and ticks around several deletes of one series. */
class SeriesRestoreTest {
    private class Device {
        val t = TestPlanner("d")
        val planner = t.planner
        val planning = Planning(planner)
        val series get() = planning.series
        private val store = PlanningStore(planner)
        val id = "s"

        suspend fun daily(rule: Recurrence = Recurrence.Daily) {
            planner.items.create(Item(id, ItemKind.TASK, "Series", sortKey = "a"))
            planner.schedules.create(Schedule("sch", id, rule, day(-10)))
            planner.writer.history.clear()
        }

        suspend fun line(offset: Int) =
            planning.days
                .day(day(offset))
                .lines
                .singleOrNull { it.item.id == id }

        suspend fun days(offsets: IntRange) = offsets.filter { line(it) != null }

        fun deleted(offset: Int) = store.loadDeleted(day(offset), day(offset)).removed.map { it.date }

        suspend fun removeOne(offset: Int) = step { assertTrue(series.removeOne(id, day(offset))) }

        suspend fun removeFollowing(offset: Int) = step { assertTrue(series.removeFollowing(id, day(offset))) }

        suspend fun restore(offset: Int) = step { assertTrue(series.restore(id, day(offset))) }

        suspend fun undo() = step { assertEquals(ReplayResult.DONE, planner.writer.undo()) }

        suspend fun redo() = step { assertEquals(ReplayResult.DONE, planner.writer.redo()) }

        private suspend fun step(change: suspend () -> Unit) {
            t.clock.nowMs += 1_000
            change()
        }
    }

    private fun device(block: suspend Device.() -> Unit) = runTest { Device().block() }

    @Test
    fun threeThisAndFollowingDeletesRestoredInAnyOrderEndWithTheWholeSeries() {
        val orders = listOf(listOf(3, 7, 9), listOf(3, 9, 7), listOf(7, 3, 9), listOf(7, 9, 3), listOf(9, 3, 7), listOf(9, 7, 3))
        orders.forEach { order ->
            device {
                daily()
                removeFollowing(9)
                removeFollowing(7)
                removeFollowing(3)

                order.forEach { restore(it) }
                assertEquals((0..20).toList(), days(0..20), "restored in the order $order")

                repeat(order.size) { undo() }
                assertEquals(listOf(0, 1, 2), days(0..20), "undone after $order")
                repeat(order.size) { redo() }
                assertEquals((0..20).toList(), days(0..20), "redone after $order")
            }
        }
    }

    @Test
    fun restoringTheLaterDeleteAloneLeavesTheEarlierDaysDeleted() =
        device {
            daily()
            removeFollowing(7)
            removeFollowing(3)

            restore(7)

            assertEquals((0..2).toList() + (7..12).toList(), days(0..12))
            assertEquals(listOf(day(3)), deleted(3))
        }

    @Test
    fun aRepeatSetSinceTheDeletesStillTakesThePlaceOfTheOldOne() =
        device {
            daily()
            removeFollowing(7)
            removeFollowing(3)
            planner.schedules.create(Schedule("new", id, Recurrence.EveryNDays(50, day(5)), day(5)))

            restore(7)

            assertEquals(listOf(5, 7), days(3..12), "only the chosen day comes back")
        }

    @Test
    fun undoKeepsTheThirtyDaysOfTheDeleteItBringsBack() =
        device {
            daily()
            removeFollowing(0)
            val deletedAt = t.clock.nowMs
            t.clock.nowMs = deletedAt + 20 * DAY_MS
            restore(0)
            removeOne(0)
            undo()
            undo()

            t.clock.nowMs = deletedAt + 30 * DAY_MS - 1_000
            assertEquals(listOf(day(0)), deleted(0))
            t.clock.nowMs = deletedAt + 30 * DAY_MS
            assertEquals(emptyList(), deleted(0))
        }

    @Test
    fun aDeletedDayCannotBeTicked() =
        device {
            daily()
            removeOne(1)

            assertFailsWith<IllegalStateException> { planning.days.setStatus(id, day(1), OccurrenceStatus.DONE) }
            assertNull(line(1))
            assertEquals(listOf(day(1)), deleted(1))
        }

    @Test
    fun undoPutsBackWhatAMoveHadWrittenOver() =
        device {
            // every other day, so that the day moved to has only a line that was added to it
            daily(Recurrence.EveryNDays(2, day(0)))
            planning.backlog.addToDay(id, day(3))
            removeOne(3)
            planning.days.moveToDate(id, day(2), day(3))
            assertTrue(planning.days.undoMove(id, day(2)))
            restore(3)
            planning.backlog.removeFromDay(id, day(3))
            // nothing deleted is under this one, and it says so
            planning.days.moveToDate(id, day(2), day(3))
            repeat(4) { undo() }

            assertTrue(planning.days.undoMove(id, day(2)))

            assertNull(line(3))
            assertEquals(listOf(day(3)), deleted(3))
        }
}
