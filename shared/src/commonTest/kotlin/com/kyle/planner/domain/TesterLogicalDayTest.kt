package com.kyle.planner.domain

import com.kyle.planner.domain.time.DayClock
import com.kyle.planner.domain.time.LogicalDay
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

private val zones = listOf("UTC", "Europe/Berlin", "America/New_York", "Asia/Kolkata", "Australia/Lord_Howe").map { TimeZone.of(it) }
private val dayStarts = listOf(LocalTime(0, 0), LocalTime(2, 0), LocalTime(2, 30), LocalTime(4, 0), LocalTime(23, 30))

/** Tester (T-020): the logical day (behaviour-rules section 1; D5, D14, PD-12). */
class TesterLogicalDayTest {
    /** Property: an instant belongs to exactly one day, the days tile the time line, and both ends agree with [LogicalDay.of]. */
    @Test
    fun everyInstantBelongsToExactlyTheDayWhoseRangeContainsIt() {
        val random = Random(20261222)
        val base = Instant.parse("2026-01-01T00:00:00Z")
        repeat(5_000) {
            val zone = zones.random(random)
            val start = dayStarts.random(random)
            val instant = base + random.nextLong(0, 3 * 365 * 24L).hours + random.nextLong(0, 3_600_000).milliseconds
            val date = LogicalDay.of(instant, zone, start)
            val range = LogicalDay.rangeOf(date, zone, start)
            val context = "$instant $zone $start -> $date $range"
            assertTrue(instant in range, context)
            assertEquals(range.endExclusive, LogicalDay.startOf(date.plus(1, DateTimeUnit.DAY), zone, start), context)
            assertEquals(date, LogicalDay.of(range.start, zone, start), context)
            assertEquals(date.plus(1, DateTimeUnit.DAY), LogicalDay.of(range.endExclusive, zone, start), context)
        }
    }

    @Test
    fun aTwoOclockDayStartKeepsTheSmallHoursOnYesterdayAcrossTheYearEnd() {
        val start = LocalTime(2, 0)
        val utc = TimeZone.UTC
        assertEquals(LocalDate(2026, 12, 31), LogicalDay.of(Instant.parse("2027-01-01T01:59:59.999Z"), utc, start))
        assertEquals(LocalDate(2027, 1, 1), LogicalDay.of(Instant.parse("2027-01-01T02:00:00Z"), utc, start))
    }

    @Test
    fun springForwardGapShiftsTheDayStartByTheGapInEveryZone() {
        // PD-12: 02:30 does not exist on a spring-forward day and becomes 03:30
        val berlin = TimeZone.of("Europe/Berlin")
        assertEquals(Instant.parse("2027-03-28T01:30:00Z"), LogicalDay.startOf(LocalDate(2027, 3, 28), berlin, LocalTime(2, 30)))
        val newYork = TimeZone.of("America/New_York")
        assertEquals(Instant.parse("2027-03-14T07:30:00Z"), LogicalDay.startOf(LocalDate(2027, 3, 14), newYork, LocalTime(2, 30)))
        // with a 02:00 start the day before the jump is 24 h and the jump day itself 23 h
        val range = LogicalDay.rangeOf(LocalDate(2027, 3, 13), newYork, LocalTime(2, 0))
        assertEquals(24.hours, range.endExclusive - range.start)
        val jump = LogicalDay.rangeOf(LocalDate(2027, 3, 14), newYork, LocalTime(2, 0))
        assertEquals(23.hours, jump.endExclusive - jump.start)
    }

    @Test
    fun fallBackDayIs25HoursAndBothRepeatedHoursBelongToIt() {
        val newYork = TimeZone.of("America/New_York")
        // 2027-11-07: 01:00 EDT (05:00Z) happens again as 01:00 EST (06:00Z)
        val start = LocalTime(1, 30)
        val date = LocalDate(2027, 11, 7)
        val range = LogicalDay.rangeOf(date, newYork, start)
        assertEquals(25.hours, range.endExclusive - range.start)
        assertEquals(Instant.parse("2027-11-07T05:30:00Z"), range.start, "the first 01:30")
        assertEquals(date, LogicalDay.of(Instant.parse("2027-11-07T06:15:00Z"), newYork, start), "01:15 the second time round")
    }

    @Test
    fun todayFollowsTheSyncedZoneOverrideAndIgnoresAnUnknownOne() {
        val instant = Instant.parse("2026-12-24T03:00:00Z")
        val clock =
            DayClock(
                object : Clock {
                    override fun now() = instant
                },
                { TimeZone.UTC },
            )
        assertEquals(LocalDate(2026, 12, 24), clock.today(Settings()))
        assertEquals(LocalDate(2026, 12, 23), clock.today(Settings(timeZoneId = "America/New_York")))
        assertEquals(LocalDate(2026, 12, 24), clock.today(Settings(timeZoneId = "Mars/Olympus_Mons")))
        assertEquals(LocalDate(2026, 12, 23), clock.today(Settings(dayStart = LocalTime(4, 0))))
    }
}
