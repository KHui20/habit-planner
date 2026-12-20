package com.kyle.planner.domain.time

import com.kyle.planner.domain.Settings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class LogicalDayTest {
    private val zone = TimeZone.of("Europe/Berlin")
    private val twoAm = LocalTime(2, 0)

    private fun at(
        text: String,
        tz: TimeZone = zone,
    ): Instant = LocalDateTime.parse(text).toInstant(tz)

    @Test
    fun beforeTheDayStartBelongsToThePreviousDay() {
        assertEquals(LocalDate(2026, 12, 19), LogicalDay.of(at("2026-12-20T01:59:59"), zone, twoAm))
        assertEquals(LocalDate(2026, 12, 20), LogicalDay.of(at("2026-12-20T02:00"), zone, twoAm))
        assertEquals(LocalDate(2026, 12, 20), LogicalDay.of(at("2026-12-20T23:59"), zone, twoAm))
        assertEquals(LocalDate(2026, 12, 20), LogicalDay.of(at("2026-12-21T01:30"), zone, twoAm))
    }

    @Test
    fun midnightDayStartIsTheCalendarDay() {
        assertEquals(LocalDate(2026, 12, 20), LogicalDay.of(at("2026-12-20T00:00"), zone, LocalTime(0, 0)))
        assertEquals(LocalDate(2026, 12, 19), LogicalDay.of(at("2026-12-19T23:59"), zone, LocalTime(0, 0)))
    }

    @Test
    fun rangeRunsFromDayStartToNextDayStart() {
        val range = LogicalDay.rangeOf(LocalDate(2026, 12, 20), zone, twoAm)
        assertEquals(InstantRange(at("2026-12-20T02:00"), at("2026-12-21T02:00")), range)
        assertTrue(at("2026-12-21T01:59") in range)
        assertFalse(at("2026-12-21T02:00") in range)
    }

    @Test
    fun dayStartInsideADstGapShiftsByTheGap() {
        // PD-12: New York springs forward 02:00 -> 03:00 on 2026-03-08, so a 02:30 day start becomes 03:30.
        val ny = TimeZone.of("America/New_York")
        val start = LogicalDay.startOf(LocalDate(2026, 3, 8), ny, LocalTime(2, 30))
        assertEquals(at("2026-03-08T03:30", ny), start)
        assertEquals(Instant.parse("2026-03-08T07:30:00Z"), start)
        // That day is 23 hours long.
        val range = LogicalDay.rangeOf(LocalDate(2026, 3, 8), ny, LocalTime(2, 30))
        assertEquals(23.hours, range.endExclusive - range.start)
    }

    @Test
    fun dayClockUsesTheSettingsZoneAndDayStart() {
        val now = at("2026-12-20T01:00")
        val clock =
            DayClock(
                object : Clock {
                    override fun now() = now
                },
                { TimeZone.UTC },
            )
        assertEquals(LocalDate(2026, 12, 19), clock.today(Settings(dayStart = twoAm, timeZoneId = "Europe/Berlin")))
        // Unknown zone ids fall back to the device zone (UTC here: 00:00Z is before a 02:00 day start).
        assertEquals(LocalDate(2026, 12, 19), clock.today(Settings(dayStart = twoAm, timeZoneId = "Nowhere/City")))
        assertEquals(LocalDate(2026, 12, 20), clock.today(Settings(dayStart = LocalTime(0, 0), timeZoneId = "Nowhere/City")))
    }
}
