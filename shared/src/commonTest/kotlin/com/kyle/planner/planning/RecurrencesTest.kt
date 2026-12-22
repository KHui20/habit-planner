package com.kyle.planner.planning

import com.kyle.planner.domain.Recurrence
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecurrencesTest {
    private val start = LocalDate(2026, 12, 1)
    private val window = start.datesTo(LocalDate(2027, 2, 28))

    private fun reference(
        rule: Recurrence,
        date: LocalDate,
    ): Boolean =
        when (rule) {
            Recurrence.Daily -> true
            is Recurrence.Weekdays -> date.dayOfWeek in rule.days
            is Recurrence.EveryNDays -> (rule.anchor.daysUntil(date)) % rule.n == 0
            is Recurrence.TimesPerWeek -> true
        }

    @Test
    fun matchesABruteForceReferenceForEveryRule() {
        val rules =
            listOf(
                Recurrence.Daily,
                Recurrence.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)),
                Recurrence.EveryNDays(3, start),
                Recurrence.EveryNDays(7, start.plus(2, DateTimeUnit.DAY)),
                Recurrence.TimesPerWeek(3),
            )
        for (rule in rules) {
            val schedule = daily("x", start, rule)
            val expected = window.filter { reference(rule, it) }
            assertEquals(expected, Recurrences.datesBetween(schedule, window.first(), window.last()), "rule $rule")
        }
    }

    @Test
    fun nothingOccursBeforeTheStartOrAfterTheEnd() {
        val schedule = daily("x", start, end = LocalDate(2026, 12, 10))
        assertFalse(Recurrences.occursOn(schedule, LocalDate(2026, 11, 30)))
        assertTrue(Recurrences.occursOn(schedule, LocalDate(2026, 12, 10)))
        assertFalse(Recurrences.occursOn(schedule, LocalDate(2026, 12, 11)))
    }

    @Test
    fun aDeletedScheduleOrOneEndedBeforeItStartedNeverOccurs() {
        assertFalse(Recurrences.occursOn(daily("x", start).copy(deleted = true), start))
        assertFalse(Recurrences.occursOn(daily("x", start, end = LocalDate(2026, 11, 1)), start))
    }

    @Test
    fun everyNDaysCountsFromTheAnchorInBothDirections() {
        val rule = Recurrence.EveryNDays(2, LocalDate(2026, 12, 10))
        val schedule = daily("x", LocalDate(2026, 12, 1), rule)
        assertTrue(Recurrences.occursOn(schedule, LocalDate(2026, 12, 4)))
        assertFalse(Recurrences.occursOn(schedule, LocalDate(2026, 12, 5)))
    }

    @Test
    fun weeksRunMondayToSunday() {
        val sunday = LocalDate(2026, 12, 27)
        assertEquals(MON, sunday.isoWeekStart())
        assertEquals(sunday, MON.isoWeekEnd())
        assertEquals(MON, MON.isoWeekStart())
        // 2026-12-28 starts ISO week 53 (2026 has 53 weeks) and 2027-01-03 is its Sunday.
        assertEquals(LocalDate(2027, 1, 3), LocalDate(2026, 12, 30).isoWeekEnd())
    }
}
