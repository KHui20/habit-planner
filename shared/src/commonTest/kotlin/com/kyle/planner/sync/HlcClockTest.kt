package com.kyle.planner.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HlcClockTest {
    private var physical = 1_000L
    private val clock = HlcClock("me", { physical })

    @Test
    fun tickFollowsPhysicalTimeAndNeverGoesBack() {
        val a = clock.tick()
        assertEquals(Hlc(1_000, 0, "me"), a)
        val b = clock.tick()
        assertEquals(Hlc(1_000, 1, "me"), b)
        physical = 500 // device clock moved backwards
        val c = clock.tick()
        assertEquals(Hlc(1_000, 2, "me"), c)
        assertTrue(a < b && b < c)
    }

    @Test
    fun receiveMovesPastTheRemoteClock() {
        val result = clock.receive(Hlc(5_000, 7, "other"))
        assertEquals(ReceiveResult.Accepted(Hlc(5_000, 8, "me")), result)
        assertTrue(clock.tick() > Hlc(5_000, 7, "other"))
    }

    @Test
    fun receiveRejectsAClockMoreThanADayAhead() {
        val ahead = Hlc(1_000 + HlcClock.DEFAULT_MAX_DRIFT_MS + 1, 0, "other")
        assertEquals(ReceiveResult.Rejected(ahead, HlcClock.DEFAULT_MAX_DRIFT_MS + 1), clock.receive(ahead))
        assertEquals(Hlc(0, 0, "me"), clock.last)
        assertIs<ReceiveResult.Accepted>(clock.receive(Hlc(1_000 + HlcClock.DEFAULT_MAX_DRIFT_MS, 0, "other")))
    }

    @Test
    fun counterOverflowAdvancesTheWallClock() {
        val full = HlcClock("me", { 0L }, persisted = Hlc(10, Hlc.MAX_COUNTER, "old"))
        assertEquals(Hlc(11, 0, "me"), full.tick())
    }

    @Test
    fun persistedClockIsResumedUnderThisDevice() {
        val resumed = HlcClock("me", { 0L }, persisted = Hlc(99, 3, "old"))
        assertEquals(Hlc(99, 3, "me"), resumed.last)
        assertEquals(Hlc(99, 4, "me"), resumed.tick())
    }
}
