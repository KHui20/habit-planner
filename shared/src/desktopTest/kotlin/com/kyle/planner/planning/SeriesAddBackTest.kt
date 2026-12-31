package com.kyle.planner.planning

import com.kyle.planner.data.ReplayResult
import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.data.TestPlanner
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val DAY_MS = 86_400_000L
private val START = LocalDate(2026, 12, 24)

private fun day(offset: Int) = START.plus(offset, DateTimeUnit.DAY)

/** T-035 (D72): Restore of "this and following" after the item has been added to the chosen day again. */
class SeriesAddBackTest {
    private class Device {
        val t = TestPlanner("d")
        val planner = t.planner
        val planning = Planning(planner)
        private val store = PlanningStore(planner)
        var id = "s"

        suspend fun daily(parent: String? = null) {
            if (parent != null) planner.items.create(Item(parent, ItemKind.TASK, "Parent", sortKey = "0"))
            planner.items.create(Item(id, ItemKind.TASK, "Series", parentId = parent, sortKey = "a"))
            planner.schedules.create(Schedule("sch", id, Recurrence.Daily, day(-10)))
            planner.writer.history.clear()
        }

        suspend fun line(offset: Int) =
            planning.days
                .day(day(offset))
                .lines
                .singleOrNull { it.item.id == id }

        /** The days of 0..6 with exactly one line of the item. */
        suspend fun days() =
            (0..6).filter { offset ->
                planning.days
                    .day(day(offset))
                    .lines
                    .count { it.item.id == id } == 1
            }

        /** Whether "Show deleted" on the day offers Restore. */
        fun offered(offset: Int): Boolean {
            val rows = store.loadDeleted(day(offset), day(offset))
            return (rows.removed + rows.stopped).count { it.item.id == id } == 1
        }

        fun logged(offset: Int) =
            planner.db.timeEntryQueries
                .selectForOccurrence(OccurrenceId.of(id, day(offset)))
                .executeAsList()
                .size

        suspend fun removeFollowing(offset: Int) = step { assertTrue(planning.series.removeFollowing(id, day(offset))) }

        suspend fun add(offset: Int) = step { assertNotNull(planning.backlog.addToDay(id, day(offset))) }

        suspend fun move(
            from: Int,
            to: Int,
        ) = step { assertTrue(planning.days.moveToDate(id, day(from), day(to)) is MoveResult.Moved) }

        suspend fun restore(offset: Int) = step { assertTrue(planning.series.restore(id, day(offset))) }

        suspend fun undo() = step { assertEquals(ReplayResult.DONE, planner.writer.undo()) }

        suspend fun redo() = step { assertEquals(ReplayResult.DONE, planner.writer.redo()) }

        suspend fun step(change: suspend () -> Unit) {
            t.clock.nowMs += 1_000
            change()
        }
    }

    private fun device(block: suspend Device.() -> Unit) = runTest { Device().block() }

    private val whole = (0..6).toList()

    @Test
    fun theAddedLineStaysWithItsTickAndTimeAndTheRepeatComesBack() =
        device {
            daily()
            removeFollowing(0)
            add(0)
            step { planning.days.setStatus(id, day(0), OccurrenceStatus.DONE) }
            step { planning.timeLog.logTime(id, day(0), 25) }
            assertTrue(offered(0))
            // what the day, week and month screens draw with "Show deleted" on
            val shown =
                planning.calendar
                    .observe(day(0), day(0), withDeleted = true)
                    .first()
                    .days
                    .single()
            assertEquals(listOf(Ghost.REMOVED), shown.ghosts.filter { it.item.id == id }.map { it.ghost })

            restore(0)
            assertEquals(whole, days())
            assertEquals(OccurrenceStatus.DONE, line(0)?.status)
            assertEquals(1, logged(0))
            assertEquals(OccurrenceStatus.OPEN, line(1)?.status)
            assertTrue(!offered(0))
        }

    @Test
    fun aSubtaskAddedToTheDayAgainGetsItsRepeatBack() =
        device {
            daily(parent = "p")
            removeFollowing(0)
            add(0)
            restore(0)
            assertEquals(whole, days())
        }

    @Test
    fun undoAndRedoGoAroundTheRestore() =
        device {
            daily()
            removeFollowing(0)
            add(0)
            restore(0)

            undo()
            assertEquals(listOf(0), days())
            assertTrue(offered(0))
            redo()
            assertEquals(whole, days())
            assertTrue(!offered(0))
            undo()
            undo()
            assertEquals(emptyList(), days())
            assertTrue(offered(0))
            restore(0)
            assertEquals(whole, days())
        }

    @Test
    fun aDayMovedOntoTheChosenOneStaysAndUndoMoveStillWorks() =
        device {
            daily()
            removeFollowing(1)
            move(0, 1)
            assertTrue(offered(1))

            restore(1)
            assertEquals(whole, days())
            assertEquals(OccurrenceStatus.MOVED, line(0)?.status)
            step { assertTrue(planning.days.undoMove(id, day(0))) }
            assertEquals(OccurrenceStatus.OPEN, line(0)?.status)
        }

    @Test
    fun theAddedLineMovedAwayDoesNotStopTheRestore() =
        device {
            daily()
            removeFollowing(1)
            add(1)
            move(1, 4)
            assertTrue(offered(1))

            restore(1)
            assertEquals(whole, days())
            assertEquals(OccurrenceStatus.MOVED, line(1)?.status)
            assertEquals(OccurrenceStatus.OPEN, line(4)?.status)
        }

    @Test
    fun theAddedLineRemovedFromTheDayDoesNotStopTheRestore() =
        device {
            daily()
            removeFollowing(1)
            add(1)
            step { assertTrue(planning.backlog.removeFromDay(id, day(1))) }
            assertTrue(offered(1))

            restore(1)
            assertEquals(whole, days())
        }

    @Test
    fun itIsOfferedFor30DaysFromTheDelete() =
        device {
            daily()
            removeFollowing(0)
            add(0)
            t.clock.nowMs += DAY_MS * (TRASH_DAYS - 1)
            assertTrue(offered(0))
            t.clock.nowMs += DAY_MS
            assertTrue(!offered(0))
            assertTrue(!planning.series.restore(id, day(0)))
        }

    @Test
    fun aRepeatSetSinceTakesTheOldOnesPlaceForGood() =
        device {
            daily()
            removeFollowing(0)
            add(0)
            // as the item page does for a day with no repeat (Commands.setRepeat)
            step {
                planner.writer.write { write ->
                    write.schedules.create(Schedule("new", id, Recurrence.Daily, day(0)))
                    write.reopenCut(planner, id, day(0))
                }
            }
            assertTrue(!offered(0))
            step { planning.seriesEdits.setRule(id, day(0), SeriesScope.THIS_AND_FOLLOWING, null) }
            assertTrue(!offered(0))
        }

    @Test
    fun aRestoredDayOfACutRepeatKeepsItsNameAfterAnUndoneChange() =
        device {
            daily()
            step { planning.seriesEdits.change(id, day(0), SeriesScope.THIS_AND_FOLLOWING, SeriesValues(notes = "undone")) }
            undo()
            step { planning.seriesEdits.change(id, day(0), SeriesScope.THIS_AND_FOLLOWING, SeriesValues(notes = "kept")) }
            step { assertTrue(planning.series.removeOne(id, day(2))) }
            removeFollowing(1)

            restore(2)
            assertEquals("kept", line(2)?.item?.notes)
            assertNull(line(3))
        }
}
