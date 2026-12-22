package com.kyle.planner.planning

import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.PushedLine
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class DayEditsTest {
    private val now = Instant.fromEpochMilliseconds(1_798_106_400_000L)

    @Test
    fun aTickWritesStatusAndCompletionTimeTogetherAndReopenClearsThem() {
        val data = planningData(listOf(task("a")), listOf(line("a")))
        val done = DayEdits.status(data, task("a"), MON, OccurrenceStatus.DONE, now)
        assertEquals(OccurrenceStatus.DONE, done.status)
        assertEquals(now, done.completedAt)
        val open = DayEdits.status(planningData(listOf(task("a")), listOf(done)), task("a"), MON, OccurrenceStatus.OPEN, now)
        assertNull(open.completedAt)
    }

    @Test
    fun movingIsNotAStatusChange() {
        val data = planningData(listOf(task("a")), listOf(line("a")))
        assertFailsWith<IllegalArgumentException> { DayEdits.status(data, task("a"), MON, OccurrenceStatus.MOVED, now) }
    }

    @Test
    fun aMovedLineRefusesEveryWriteExceptUndoMove() {
        val moved = line("a", status = OccurrenceStatus.MOVED, movedTo = TUE)
        val data = planningData(listOf(task("a")), listOf(moved))
        assertFailsWith<IllegalStateException> { DayEdits.status(data, task("a"), MON, OccurrenceStatus.DONE, now) }
        assertFailsWith<IllegalStateException> { DayEdits.addition(data, task("a"), MON) }
        assertFailsWith<IllegalStateException> { DayEdits.checkNotMoved(data, "a", MON) }
    }

    @Test
    fun moveMarksTheSourceMovedAndCopiesAnUntickedLineToTheTarget() {
        val ticked = line("a", start = at(9), minutes = 30).copy(completedAt = now)
        val data = planningData(listOf(task("a")), listOf(ticked))
        val result = assertIs<MoveResult.Moved>(DayEdits.move(data, "a", MON, TUE))
        assertEquals(OccurrenceStatus.MOVED, result.source.status)
        assertEquals(TUE, result.source.movedTo)
        assertEquals(OccurrenceStatus.OPEN, result.target.status)
        assertNull(result.target.completedAt)
        assertEquals(TUE, result.target.date)
        assertEquals(at(9), result.target.plannedStart)
    }

    @Test
    fun moveRefusesWhenTheLineIsNotThereOrAlreadyOnTheTarget() {
        val data = planningData(listOf(task("a")), listOf(line("a"), line("a", TUE)))
        assertEquals(MoveResult.AlreadyOnTarget, DayEdits.move(data, "a", MON, TUE))
        assertEquals(MoveResult.NotOnSourceDay, DayEdits.move(data, "b", MON, TUE))
        assertEquals(MoveResult.NotOnSourceDay, DayEdits.move(data, "a", MON, MON))
    }

    @Test
    fun movingBackToTheOriginalDayIsAnUndoWhileUntouchedElseRefused() {
        val moved = line("a", status = OccurrenceStatus.MOVED, movedTo = TUE)
        val untouched = planningData(listOf(task("a")), listOf(moved, line("a", TUE)))
        assertIs<MoveResult.Undone>(DayEdits.move(untouched, "a", TUE, MON))

        val ticked = planningData(listOf(task("a")), listOf(moved, line("a", TUE, status = OccurrenceStatus.DONE)))
        assertEquals(MoveResult.MovedAwayFromTarget, DayEdits.move(ticked, "a", TUE, MON))
    }

    @Test
    fun undoMoveReopensTheLineRemovesTheCopyAndSettlesPushedLines() {
        // Tuesday: x 09:00-09:30 and y 09:30-10:00. "a" (09:00, 30 min) was moved there and pushed both down by 30 minutes.
        val pushed =
            listOf(
                PushedLine("x", at(9), 0, at(9, 30), 0, 30),
                PushedLine("y", at(9, 30), 0, at(10), 0, 30),
            )
        val source = line("a", status = OccurrenceStatus.MOVED, movedTo = TUE, start = at(9), minutes = 30, pushed = pushed)
        val data =
            planningData(
                listOf(task("a"), task("x"), task("y")),
                listOf(
                    source,
                    line("a", TUE, start = at(9), minutes = 30),
                    line("x", TUE, start = at(9, 30), minutes = 30),
                    line("y", TUE, start = at(10), minutes = 30),
                ),
            )
        val undo = assertNotNull(DayEdits.undoMove(data, "a", MON))
        assertEquals(OccurrenceStatus.OPEN, undo.restored.status)
        assertNull(undo.restored.movedTo)
        assertTrue(undo.restored.pushed.isEmpty())
        assertIs<Removal.Tombstone>(undo.targetRemoval)
        assertEquals(mapOf("x" to at(9), "y" to at(9, 30)), undo.restores.starts())
    }

    @Test
    fun undoMoveLeavesPushedLinesThatWereEditedSinceAndNeverCreatesOverlaps() {
        val pushed = listOf(PushedLine("x", at(9), 0, at(9, 30), 0, 30))
        val source = line("a", status = OccurrenceStatus.MOVED, movedTo = TUE, start = at(9), minutes = 30, pushed = pushed)
        val data =
            planningData(
                listOf(task("a"), task("x"), task("z")),
                listOf(
                    source,
                    line("a", TUE, start = at(9), minutes = 30),
                    // x was resized after the move, so it counts as edited and stays; z was added after the move.
                    line("x", TUE, start = at(9, 30), minutes = 45),
                    line("z", TUE, start = at(10, 15), minutes = 15),
                ),
            )
        val undo = assertNotNull(DayEdits.undoMove(data, "a", MON))
        assertTrue(undo.restores.none { it.itemId == "x" || it.itemId == "z" })
    }

    @Test
    fun undoMoveIsRefusedOnceTheMovedLineWasTicked() {
        val source = line("a", status = OccurrenceStatus.MOVED, movedTo = TUE)
        val data = planningData(listOf(task("a")), listOf(source, line("a", TUE, status = OccurrenceStatus.DONE)))
        assertNull(DayEdits.undoMove(data, "a", MON))
    }

    @Test
    fun additionGoesAtTheEndOfTheChecklistAndIsNullWhenAlreadyPlanned() {
        val data = planningData(listOf(task("a"), task("b")), listOf(line("a", sortKey = "V")))
        val added = assertNotNull(DayEdits.addition(data, task("b"), MON))
        assertTrue(added.sortKey > "V")
        assertNull(DayEdits.addition(data, task("a"), MON))
    }

    @Test
    fun removalSkipsAScheduledLineAndTombstonesAnAdHocOne() {
        val data =
            planningData(
                listOf(habit("h"), task("t")),
                listOf(line("t")),
                schedules = listOf(daily("h")),
            )
        assertIs<Removal.Skip>(DayEdits.removal(data, "h", MON))
        assertIs<Removal.Tombstone>(DayEdits.removal(data, "t", MON))
        assertNull(DayEdits.removal(data, "nope", MON))
    }

    @Test
    fun copiesAreUntickedKeepTheTimeFrameAndLandOnceForHabits() {
        val ticked = line("t", start = at(9), minutes = 30, status = OccurrenceStatus.DONE).copy(completedAt = now)
        val data =
            planningData(
                listOf(habit("h"), task("t")),
                listOf(ticked, line("h", status = OccurrenceStatus.DONE)),
                schedules = listOf(daily("h")),
            )
        // The habit already has its (virtual) line on Tuesday, so only the task is copied.
        val copies = DayEdits.copies(data, MON, TUE)
        assertEquals(listOf("t"), copies.map { it.itemId })
        val copy = copies.single()
        assertEquals(OccurrenceStatus.OPEN, copy.status)
        assertNull(copy.completedAt)
        assertEquals(TUE, copy.date)
        assertEquals(at(9), copy.plannedStart)
    }

    @Test
    fun copiesSkipItemsMovedAwayFromTheTargetDay() {
        val movedAway = line("t", TUE, status = OccurrenceStatus.MOVED, movedTo = MON.plus(2, DateTimeUnit.DAY))
        val data = planningData(listOf(task("t")), listOf(line("t"), movedAway))
        // copies() proposes the line; the one placement function (Timeline.place) then refuses to write over the MOVED row.
        val proposed = DayEdits.copies(data, MON, TUE)
        assertTrue(Timeline.place(data, TUE, proposed).created.isEmpty())
    }

    @Test
    fun copyWeekLandsItemsOnTheSameWeekday() {
        val nextMon = MON.plus(7, DateTimeUnit.DAY)
        val data = planningData(listOf(task("a"), task("b")), listOf(line("a", MON), line("b", MON.plus(3, DateTimeUnit.DAY))))
        val copies = DayEdits.weekCopies(data, MON.plus(2, DateTimeUnit.DAY), nextMon.plus(4, DateTimeUnit.DAY))
        assertEquals(mapOf("a" to nextMon, "b" to nextMon.plus(3, DateTimeUnit.DAY)), copies.associate { it.itemId to it.date })
    }
}
