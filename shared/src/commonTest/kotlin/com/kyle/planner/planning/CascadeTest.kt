package com.kyle.planner.planning

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CascadeTest {
    private val slots = listOf(Slot("a", 0, 30), Slot("b", 45, 30), Slot("c", 75, 15))

    @Test
    fun resizeRepacksLaterLinesAndKeepsTheirGaps() {
        val out = Cascade.resize(slots, "a", 60)
        // b follows a after the original 15-minute gap; c follows b with no gap.
        assertEquals(listOf(0, 75, 105), out.map { it.start })
        assertEquals(listOf(60, 30, 15), out.map { it.minutes })
    }

    @Test
    fun removeCloseTheHoleFromTheFirstStart() {
        val out = Cascade.remove(slots, "a")
        assertEquals(listOf("b", "c"), out.map { it.id })
        assertEquals(listOf(0, 30), out.map { it.start })
    }

    @Test
    fun moveKeepsTheFirstStartAndRepacks() {
        val out = Cascade.move(slots, "a", 2)
        assertEquals(listOf("b", "c", "a"), out.map { it.id })
        assertEquals(0, out.first().start)
        out.zipWithNext { x, y -> assertEquals(true, y.start >= x.end, "no overlap between ${x.id} and ${y.id}") }
    }

    @Test
    fun placeInsertsByStartAndPushesLaterLinesJustFarEnough() {
        val out = Cascade.place(slots, "d", 10, 20)
        assertEquals(listOf("a", "d", "b", "c"), out.map { it.id })
        // d starts right after a (30), b moves from 45 to 50, c from 75 to 80.
        assertEquals(listOf(0, 30, 50, 80), out.map { it.start })
    }

    @Test
    fun placeAtAFreeStartDoesNotMoveAnything() {
        val out = Cascade.place(listOf(Slot("a", 0, 30), Slot("b", 100, 30)), "d", 40, 20)
        assertEquals(listOf(0, 40, 100), out.map { it.start })
    }

    @Test
    fun placeReplacesAnExistingSlotOfTheSameId() {
        val out = Cascade.place(slots, "a", 200, 10)
        assertEquals(listOf("b", "c", "a"), out.map { it.id })
        assertEquals(200, out.last().start)
    }

    @Test
    fun settleReturnsToTheEarliestFreeStartNeverLaterThanNow() {
        val pushed = listOf(Slot("b", 80, 30))
        assertEquals(45, Cascade.settle(pushed, "b", 45).single().start)
        val blocked = listOf(Slot("x", 40, 30), Slot("b", 80, 30))
        assertEquals(70, Cascade.settle(blocked, "b", 45).first { it.id == "b" }.start)
        val alreadyEarlier = listOf(Slot("b", 20, 30))
        assertEquals(20, Cascade.settle(alreadyEarlier, "b", 45).single().start)
    }

    @Test
    fun unknownIdIsRejected() {
        assertFailsWith<IllegalArgumentException> { Cascade.resize(slots, "zzz", 5) }
    }
}
