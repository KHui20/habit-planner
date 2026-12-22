package com.kyle.planner.ui.model

import com.kyle.planner.domain.Recurrence
import com.kyle.planner.planning.MoveResult
import com.kyle.planner.planning.Progress
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class FormatAndInputTest {
    @Test
    fun parseTimeAcceptsCommonShapes() {
        assertEquals(LocalTime(7, 30), Input.parseTime("07:30"))
        assertEquals(LocalTime(7, 30), Input.parseTime(" 730 "))
        assertEquals(LocalTime(7, 30), Input.parseTime("7.30"))
        assertEquals(LocalTime(9, 0), Input.parseTime("9"))
        assertEquals(LocalTime(23, 59), Input.parseTime("2359"))
        assertNull(Input.parseTime("24:00"))
        assertNull(Input.parseTime("12:60"))
        assertNull(Input.parseTime(""))
        assertNull(Input.parseTime("12345"))
        assertNull(Input.parseTime("ab"))
    }

    @Test
    fun parseMinutesIs1To1440() {
        assertEquals(1, Input.parseMinutes("1"))
        assertEquals(1440, Input.parseMinutes(" 1440 "))
        assertNull(Input.parseMinutes("0"))
        assertNull(Input.parseMinutes("1441"))
        assertNull(Input.parseMinutes("x"))
    }

    @Test
    fun timeRangeShowsEndAndNextDaySuffix() {
        assertNull(Format.timeRange(null, 30))
        assertEquals("07:30", Format.timeRange(LocalTime(7, 30), null))
        assertEquals("07:30–08:00", Format.timeRange(LocalTime(7, 30), 30))
        assertEquals("23:30–00:30 · +1 day", Format.timeRange(LocalTime(23, 30), 60, 1))
        assertEquals("00:10 · +2 days", Format.timeRange(LocalTime(0, 10), 0, 2))
    }

    @Test
    fun clockAndMinutes() {
        assertEquals("0:05", Format.clock(5.seconds))
        assertEquals("12:34", Format.clock(754.seconds))
        assertEquals("1:02:03", Format.clock(3723.seconds))
        assertEquals("0:00", Format.clock((-4).seconds))
        assertEquals("45 min", Format.minutes(45))
        assertEquals("1 h 05 min", Format.minutes(65))
    }

    @Test
    fun loggedPrefersTheTargetAndHidesZero() {
        assertEquals("30/60 min", Format.logged(30.minutes, 60))
        assertEquals("0/60 min", Format.logged(0.minutes, 60))
        assertEquals("1 h 30 min", Format.logged(90.minutes, null))
        assertNull(Format.logged(0.minutes, null))
    }

    @Test
    fun smallFormats() {
        assertEquals("2/5", Format.progress(Progress(2, 5)))
        assertNull(Format.progress(null))
        assertEquals("67 %", Format.percent(67))
        assertEquals("—", Format.percent(null))
        assertNull(Format.priority(0))
        assertEquals("High", Format.priority(3))
        assertNull(Format.priority(9))
        assertEquals("09:05", Format.time(LocalTime(9, 5)))
    }

    @Test
    fun repeatLabels() {
        assertEquals("Once", Format.repeat(null))
        assertEquals("Every day", Format.repeat(Recurrence.Daily))
        assertEquals("Mon, Thu, Sun", Format.repeat(Recurrence.Weekdays(setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.THURSDAY))))
        assertEquals("Every day", Format.repeat(Recurrence.EveryNDays(1, LocalDate(2026, 1, 1))))
        assertEquals("Every 3 days", Format.repeat(Recurrence.EveryNDays(3, LocalDate(2026, 1, 1))))
        assertEquals("3× per week", Format.repeat(Recurrence.TimesPerWeek(3)))
    }

    @Test
    fun plusMinutesWrapsAtMidnight() {
        assertEquals(LocalTime(0, 30), plusMinutes(LocalTime(23, 30), 60))
        assertEquals(" · +1 day", nextDay(1))
        assertEquals("", nextDay(0))
    }

    @Test
    fun dateLabels() {
        val today = LocalDate(2026, 12, 22)
        assertEquals("Today", Dates.dayTitle(today, today))
        assertEquals("Tomorrow", Dates.dayTitle(LocalDate(2026, 12, 23), today))
        assertEquals("Yesterday", Dates.dayTitle(LocalDate(2026, 12, 21), today))
        assertEquals("Fri, Dec 25", Dates.dayTitle(LocalDate(2026, 12, 25), today))
        assertEquals("Tuesday, December 22, 2026", Dates.longDate(today))
        assertEquals("December 2026", Dates.monthTitle(today))
        assertEquals("Tu", Dates.dayLetter(DayOfWeek.TUESDAY))
    }

    @Test
    fun monthGridIsMondayFirstAndPaddedToWholeWeeks() {
        val grid = Dates.monthGrid(LocalDate(2026, 12, 15))
        assertEquals(5, grid.size)
        assertEquals(listOf(null, LocalDate(2026, 12, 1)), grid.first().take(2))
        assertEquals(LocalDate(2026, 12, 31), grid.last().filterNotNull().last())
        assertEquals(31, grid.sumOf { week -> week.count { it != null } })
        assertEquals(true, grid.all { it.size == 7 })
    }

    @Test
    fun messages() {
        val d = LocalDate(2026, 12, 22)
        assertEquals("3 of 5 done", Messages.doneOf(3 to 5))
        assertEquals("—", Messages.doneOf(0 to 0))
        assertEquals("—", Messages.doneOf(null))
        assertEquals("Nothing to move", Messages.moved(MoveResult.NotOnSourceDay, d))
        assertEquals("Already on Tue, Dec 22", Messages.moved(MoveResult.AlreadyOnTarget, d))
        assertEquals("Added to Tue, Dec 22", Messages.added(true, d))
        assertEquals("Already on Tue, Dec 22", Messages.added(false, d))
    }

    @Test
    fun reorderPassesANeighbourPastHalfItsHeight() {
        val heights = mapOf(0 to 100, 1 to 100, 2 to 100, 3 to 100)
        assertEquals(1, Reorder.target(1, 40f, heights, 4))
        assertEquals(2, Reorder.target(1, 60f, heights, 4))
        assertEquals(0, Reorder.target(1, -60f, heights, 4))
        assertEquals(3, Reorder.target(1, 1000f, heights, 4))
        assertEquals(0, Reorder.target(0, -1000f, heights, 4))
    }

    @Test
    fun reorderShiftsRowsBetweenFromAndTo() {
        assertEquals(-80, Reorder.shift(index = 2, from = 1, to = 3, draggedHeight = 80))
        assertEquals(80, Reorder.shift(index = 0, from = 2, to = 0, draggedHeight = 80))
        assertEquals(0, Reorder.shift(index = 4, from = 1, to = 3, draggedHeight = 80))
        assertEquals(0, Reorder.shift(index = 1, from = 1, to = 3, draggedHeight = 80))
    }
}
