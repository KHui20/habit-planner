package com.kyle.planner.ui.model

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import kotlin.test.Test
import kotlin.test.assertEquals

private val MIDNIGHT = LocalTime(0, 0)

private fun min(
    h: Int,
    m: Int = 0,
) = h * 60 + m

class CalendarGridTest {
    @Test
    fun theMonthGridIsSixWeeksFromAMonday() {
        for (month in 1..12) {
            val (from, to) = CalendarGrid.monthRange(LocalDate(2027, month, 15))
            assertEquals(DayOfWeek.MONDAY, from.dayOfWeek)
            assertEquals(41, from.daysUntil(to))
            assertEquals(true, from <= LocalDate(2027, month, 1))
        }
        assertEquals(LocalDate(2026, 11, 30), CalendarGrid.monthRange(LocalDate(2026, 12, 31)).first)
    }

    @Test
    fun aTapTakesTheHalfHourItIsIn() {
        assertEquals(min(14) to 30, CalendarGrid.tapSlot(min(14, 29) + 0.9f, MIDNIGHT))
        assertEquals(min(14, 30) to 30, CalendarGrid.tapSlot(min(14, 30).toFloat(), MIDNIGHT))
        assertEquals(min(23, 30) to 30, CalendarGrid.tapSlot(min(30).toFloat(), MIDNIGHT))
    }

    @Test
    fun aDragTakesTheQuartersItCoversInEitherDirection() {
        assertEquals(min(14) to 30, CalendarGrid.dragSlot(min(14) + 1f, min(14, 30) - 1f, MIDNIGHT))
        assertEquals(min(14) to 30, CalendarGrid.dragSlot(min(14, 30).toFloat(), min(14).toFloat(), MIDNIGHT))
        assertEquals(min(14) to 90, CalendarGrid.dragSlot(min(14, 3).toFloat(), min(15, 20).toFloat(), MIDNIGHT))
        assertEquals(min(14) to 15, CalendarGrid.dragSlot(min(14, 2).toFloat(), min(14, 4).toFloat(), MIDNIGHT))
    }

    @Test
    fun timesSnapToTheClockWhateverTheDayStart() {
        val start = LocalTime(2, 10)
        // logical minute 0 is 02:10, so the 02:30 boundary is at logical minute 20
        assertEquals(20 to 30, CalendarGrid.tapSlot(25f, start))
    }

    @Test
    fun aSmallDragLeavesStartAndLengthAlone() {
        assertEquals(min(9, 7), CalendarGrid.movedStart(min(9, 7), 7f, MIDNIGHT))
        assertEquals(min(9, 30), CalendarGrid.movedStart(min(9, 7), 25f, MIDNIGHT))
        assertEquals(0, CalendarGrid.movedStart(min(1), -500f, MIDNIGHT))
        assertEquals(min(23, 45), CalendarGrid.movedStart(min(23), 500f, MIDNIGHT))
        assertEquals(20, CalendarGrid.resized(min(9), 20, -7f, MIDNIGHT))
        assertEquals(90, CalendarGrid.resized(min(9), 30, 60f, MIDNIGHT))
        assertEquals(15, CalendarGrid.resized(min(9), 60, -500f, MIDNIGHT))
    }

    @Test
    fun aBlockPastTheEndOfTheDayNeverMovesEarlierWhenDraggedDown() {
        assertEquals(min(24), CalendarGrid.movedStart(min(24), 30f, MIDNIGHT))
        assertEquals(min(25, 10), CalendarGrid.movedStart(min(25, 10), 300f, MIDNIGHT))
        // up onto the day itself: the time it is dropped on
        assertEquals(min(23, 30), CalendarGrid.movedStart(min(24), -30f, MIDNIGHT))
        assertEquals(min(23, 45), CalendarGrid.movedStart(min(26), -135f, MIDNIGHT))
    }

    @Test
    fun aBlockPastTheEndOfTheDayStaysUntilADragUpReachesTheDay() {
        // only a time on the day can be set: a small drag up must not turn 02:00 "+1 day" into 23:45
        assertEquals(min(26), CalendarGrid.movedStart(min(26), -15f, MIDNIGHT))
        assertEquals(min(25), CalendarGrid.movedStart(min(25), -30f, MIDNIGHT))
        assertEquals(min(26), CalendarGrid.movedStart(min(26), -120f, MIDNIGHT))
    }

    @Test
    fun overlappingBlocksShareTheWidthAndOthersDoNot() {
        val lanes = CalendarGrid.lanes(listOf(0 to 60, 30 to 90, 60 to 120, 200 to 230, 230 to 260))
        assertEquals(listOf(Lane(0, 2), Lane(1, 2), Lane(0, 2), Lane(0, 1), Lane(0, 1)), lanes)
    }
}
