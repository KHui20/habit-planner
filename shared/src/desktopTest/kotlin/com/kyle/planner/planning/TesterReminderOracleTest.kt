@file:Suppress(
    "MaxLineLength",
    "LongMethod",
    "CyclomaticComplexMethod",
    "MagicNumber",
    "ReturnCount",
    "ComplexCondition",
    "SwallowedException",
    "LoopWithTooManyJumpStatements",
)

package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinLocalTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/*
 * Tester (T-023): `Reminders` against an oracle written from the rules with java.time only (none of the app's
 * recurrence, logical-day or line-building code).
 */

private val REM_ZONES =
    listOf(
        "UTC",
        "Europe/London",
        "America/New_York",
        "Australia/Lord_Howe",
        "America/Santiago",
        "America/Havana",
        "Africa/Casablanca",
        "Asia/Kathmandu",
    )

private data class RemRule(
    val type: Int,
    val days: Set<Int>,
    val n: Int,
    val anchor: LocalDate,
)

private data class RemItem(
    val id: String,
    val reminder: Int?,
    val defaultStart: LocalTime?,
    val archived: Boolean,
    val deleted: Boolean,
)

private data class RemSchedule(
    val item: String,
    val rule: RemRule,
    val start: LocalDate,
    val end: LocalDate?,
    val deleted: Boolean,
)

private data class RemLine(
    val status: OccurrenceStatus,
    val start: LocalTime?,
    val offset: Int,
)

private data class RemWorld(
    val items: List<RemItem>,
    val schedules: List<RemSchedule>,
    val lines: Map<Pair<String, LocalDate>, RemLine>,
    val dayStart: LocalTime,
    val zone: ZoneId,
)

private data class RemExpected(
    val key: String,
    val at: Instant,
)

private fun RemSchedule.covers(date: LocalDate): Boolean {
    if (deleted || (end != null && end < start) || date < start || (end != null && date > end)) return false
    return when (rule.type) {
        0 -> true
        1 -> date.dayOfWeek.value in rule.days
        2 -> Math.floorMod(ChronoUnit.DAYS.between(rule.anchor, date), rule.n.toLong()) == 0L
        else -> true
    }
}

private fun RemWorld.reminderAt(
    item: RemItem,
    date: LocalDate,
): Instant? {
    val before = item.reminder ?: return null
    if (item.archived || item.deleted) return null
    val stored = lines[item.id to date]
    val scheduled = schedules.any { it.item == item.id && it.covers(date) }
    val line = stored ?: if (scheduled) RemLine(OccurrenceStatus.OPEN, item.defaultStart, 0) else return null
    val start = line.start ?: return null
    if (line.status != OccurrenceStatus.OPEN) return null
    if (quotaMet(item.id, date)) return null
    val day = date.plusDays((line.offset + if (start < dayStart) 1 else 0).toLong())
    // java.time: a skipped time moves on by the gap, a doubled time is the first
    return LocalDateTime
        .of(day, start)
        .atZone(zone)
        .toInstant()
        .minusSeconds(before * 60L)
}

/** D60: a times-per-week line is quiet once its Monday-to-Sunday week holds the quota of ticks. */
private fun RemWorld.quotaMet(
    itemId: String,
    date: LocalDate,
): Boolean {
    val rule = schedules.firstOrNull { it.item == itemId && it.covers(date) }?.rule
    if (rule == null || rule.type != 3) return false
    val monday = date.minusDays(date.dayOfWeek.value - 1L)
    val ticks = (0L..6L).count { lines[itemId to monday.plusDays(it)]?.status == OccurrenceStatus.DONE }
    // as `data()` builds the rule
    return ticks >= 1 + rule.n % 7
}

private fun RemWorld.today(now: Instant): LocalDate {
    val date = now.atZone(zone).toLocalDate()
    return if (now >= LocalDateTime.of(date, dayStart).atZone(zone).toInstant()) date else date.minusDays(1)
}

private fun RemWorld.upcoming(now: Instant): List<RemExpected> {
    val today = today(now)
    val out = mutableListOf<RemExpected>()
    // lines go back well past anything that can still ring (offsets here are at most 6 days)
    var date = today.minusDays(45)
    while (date <= today.plusDays(30)) {
        items.forEach { item ->
            val at = reminderAt(item, date)
            if (at != null && at > now) out += RemExpected("${item.id}:$date", at)
        }
        date = date.plusDays(1)
    }
    return out.sortedWith(compareBy({ it.at }, { it.key })).take(100)
}

private val REM_TRANSITIONS =
    listOf(
        LocalDate.of(2027, 3, 14),
        LocalDate.of(2027, 3, 28),
        LocalDate.of(2027, 4, 4),
        LocalDate.of(2027, 9, 5),
        LocalDate.of(2027, 10, 3),
        LocalDate.of(2027, 10, 31),
        LocalDate.of(2027, 11, 7),
        LocalDate.of(2027, 1, 1),
    )

private fun Random.time(): LocalTime =
    if (nextInt(3) == 0) {
        LocalTime.of(nextInt(5), listOf(0, 1, 30, 59)[nextInt(4)])
    } else {
        LocalTime.of(nextInt(24), nextInt(12) * 5)
    }

private fun Random.world(centre: LocalDate): RemWorld {
    val items =
        List(1 + nextInt(7)) { i ->
            RemItem(
                id = "i$i",
                reminder = if (nextInt(5) == 0) null else listOf(0, 1, 5, 10, 60, 90, 720, 1439, 1440, nextInt(1441))[nextInt(10)],
                defaultStart = if (nextInt(5) == 0) null else time(),
                archived = nextInt(10) == 0,
                deleted = nextInt(10) == 0,
            )
        }
    val schedules =
        items.flatMap { item ->
            List(listOf(0, 0, 1, 1, 1, 2)[nextInt(6)]) {
                val start = centre.plusDays(nextInt(-60, 30).toLong())
                RemSchedule(
                    item.id,
                    RemRule(
                        nextInt(4),
                        (1..7)
                            .filter {
                                nextBoolean()
                            }.toSet()
                            .ifEmpty { setOf(1 + nextInt(7)) },
                        1 + nextInt(9),
                        centre.plusDays(nextInt(-90, 90).toLong()),
                    ),
                    start,
                    if (nextInt(3) == 0) start.plusDays(nextInt(-2, 60).toLong()) else null,
                    nextInt(8) == 0,
                )
            }
        }
    val lines = mutableMapOf<Pair<String, LocalDate>, RemLine>()
    repeat(nextInt(60)) {
        val item = items[nextInt(items.size)]
        lines[item.id to centre.plusDays(nextInt(-12, 45).toLong())] =
            RemLine(
                if (nextInt(3) == 0) OccurrenceStatus.entries[nextInt(4)] else OccurrenceStatus.OPEN,
                if (nextInt(5) == 0) null else time(),
                if (nextInt(4) == 0) nextInt(7) else 0,
            )
    }
    val dayStart =
        listOf(
            LocalTime.MIDNIGHT,
            LocalTime.of(2, 0),
            LocalTime.of(2, 30),
            LocalTime.of(1, 30),
            LocalTime.of(5, 0),
            LocalTime.of(23, 0),
        )[nextInt(6)]
    return RemWorld(items, schedules, lines, dayStart, ZoneId.of(REM_ZONES[nextInt(REM_ZONES.size)]))
}

private fun RemWorld.data(): PlanningData {
    val domainItems =
        items.map {
            Item(
                it.id,
                ItemKind.TASK,
                it.id,
                sortKey = it.id,
                defaultStartTime = it.defaultStart?.toKotlinLocalTime(),
                archived = it.archived,
                deleted = it.deleted,
                reminderMinutesBefore = it.reminder,
            )
        }
    val domainSchedules =
        schedules.mapIndexed { n, s ->
            val rule =
                when (s.rule.type) {
                    0 -> Recurrence.Daily
                    1 ->
                        Recurrence.Weekdays(
                            s.rule.days
                                .map { DayOfWeek(it) }
                                .toSet(),
                        )
                    2 -> Recurrence.EveryNDays(s.rule.n, s.rule.anchor.toKotlinLocalDate())
                    else -> Recurrence.TimesPerWeek(1 + s.rule.n % 7)
                }
            Schedule("s$n", s.item, rule, s.start.toKotlinLocalDate(), s.end?.toKotlinLocalDate(), s.deleted)
        }
    val occurrences =
        lines.map { (key, line) ->
            Occurrence(
                key.first,
                key.second.toKotlinLocalDate(),
                line.status,
                plannedStart = line.start?.toKotlinLocalTime(),
                startDayOffset = line.offset,
            )
        }
    return PlanningData(
        domainItems,
        emptyList(),
        domainSchedules,
        occurrences,
        emptyList(),
        emptySet(),
        emptyList(),
        Settings(dayStart.toKotlinLocalTime()),
        emptyList(),
    )
}

private fun Instant.k() = kotlin.time.Instant.fromEpochMilliseconds(toEpochMilli())

class TesterReminderOracleTest {
    @Test
    fun upcomingEqualsTheOracleOverRandomWorldsAroundClockChanges() {
        var reminders = 0
        var capped = 0
        repeat(6000) { seed ->
            val random = Random(seed)
            val centre = REM_TRANSITIONS[random.nextInt(REM_TRANSITIONS.size)]
            val world = random.world(centre)
            val now = LocalDateTime.of(centre.plusDays(random.nextInt(-35, 5).toLong()), random.time()).atZone(world.zone).toInstant()
            val expected = world.upcoming(now)
            val actual = Reminders.upcoming(world.data(), now.k(), TimeZone.of(world.zone.id))
            assertEquals(
                expected.map {
                    it.key to it.at.toEpochMilli()
                },
                actual.map { it.key to it.fireAt.toEpochMilliseconds() },
                "seed $seed ${world.zone} dayStart ${world.dayStart} now $now",
            )
            reminders += expected.size
            if (expected.size == 100) capped++
        }
        assertTrue(reminders > 100_000 && capped > 5, "the worlds are not rich enough: $reminders reminders, $capped capped")
    }

    @Test
    fun denselyTickedWeeklyHabitsEqualTheOracleAcrossWeekEnds() {
        var silenced = 0
        var rang = 0
        repeat(3000) { seed ->
            val random = Random(50_000 + seed)
            val centre = REM_TRANSITIONS[random.nextInt(REM_TRANSITIONS.size)]
            val base = random.world(centre)
            val items =
                base.items.map {
                    it.copy(
                        reminder = it.reminder ?: 1440,
                        defaultStart = it.defaultStart ?: random.time(),
                        archived = false,
                    )
                }
            val density = 1 + random.nextInt(6)
            val world =
                base.copy(
                    items = items,
                    schedules =
                        items.map {
                            RemSchedule(
                                it.id,
                                RemRule(3, emptySet(), random.nextInt(7), centre),
                                centre.minusDays(random.nextInt(8, 40).toLong()),
                                null,
                                false,
                            )
                        },
                    lines =
                        items
                            .flatMap { item ->
                                (-14L..45L).filter { random.nextInt(7) < density }.map { day ->
                                    val status =
                                        if (random.nextInt(3) ==
                                            0
                                        ) {
                                            OccurrenceStatus.entries[random.nextInt(4)]
                                        } else {
                                            OccurrenceStatus.DONE
                                        }
                                    val start = if (random.nextInt(8) == 0) null else random.time()
                                    (item.id to centre.plusDays(day)) to RemLine(status, start, if (random.nextInt(5) == 0) 1 else 0)
                                }
                            }.toMap(),
                )
            val now = LocalDateTime.of(centre.plusDays(random.nextInt(-10, 3).toLong()), random.time()).atZone(world.zone).toInstant()
            val expected = world.upcoming(now)
            val actual = Reminders.upcoming(world.data(), now.k(), TimeZone.of(world.zone.id))
            assertEquals(
                expected.map {
                    it.key to it.at.toEpochMilli()
                },
                actual.map { it.key to it.fireAt.toEpochMilliseconds() },
                "seed $seed ${world.zone} dayStart ${world.dayStart} now $now",
            )
            rang += expected.size
            silenced +=
                world
                    .copy(
                        lines =
                            world.lines.mapValues { (_, l) ->
                                if (l.status ==
                                    OccurrenceStatus.DONE
                                ) {
                                    l.copy(status = OccurrenceStatus.SKIPPED)
                                } else {
                                    l
                                }
                            },
                    ).upcoming(now)
                    .size -
                expected.size
        }
        assertTrue(rang > 10_000 && silenced > 10_000, "not a mix of quiet and ringing weeks: rang $rang, silenced $silenced")
    }

    @Test
    fun planCancelsExactlyTheStaleAlarmsAndKeepsThoseJustDue() {
        var kept = 0
        repeat(3000) { seed ->
            val random = Random(10_000 + seed)
            val centre = REM_TRANSITIONS[random.nextInt(REM_TRANSITIONS.size)]
            val world = random.world(centre)
            val zone = TimeZone.of(world.zone.id)
            val earlier = LocalDateTime.of(centre.plusDays(random.nextInt(-20, 5).toLong()), random.time()).atZone(world.zone).toInstant()
            val now = earlier.plusSeconds(listOf(0L, 30L, 3600L, 11 * 3600L, 13 * 3600L, 86_400L)[random.nextInt(6)])
            val today = world.today(now)
            val previous =
                (
                    world.upcoming(earlier).map {
                        Reminder(it.key.substringBefore(':'), LocalDate.parse(it.key.substringAfter(':')).toKotlinLocalDate(), it.at.k())
                    } +
                        List(random.nextInt(5)) {
                            Reminder("ghost", today.toKotlinLocalDate(), now.minusSeconds(random.nextInt(-100_000, 100_000).toLong()).k())
                        }
                ).shuffled(random)
            val expected = world.upcoming(now)
            val setKeys = expected.map { it.key }.toSet()
            val keep =
                previous.filter { p ->
                    val item = world.items.firstOrNull { it.id == p.itemId }
                    val date = LocalDate.parse(p.date.toString())
                    val at = Instant.ofEpochMilli(p.fireAt.toEpochMilliseconds())
                    p.key !in setKeys &&
                        at <= now &&
                        ChronoUnit.MILLIS.between(at, now) <= 12 * 3_600_000L &&
                        date >= today.minusDays(7) &&
                        date <= today.plusDays(30) &&
                        item != null &&
                        world.reminderAt(item, date) == at
                }
            val plan = Reminders.plan(previous, world.data(), now.k(), zone)
            assertEquals(expected.map { it.key }, plan.set.map { it.key }, "seed $seed set")
            assertEquals(keep.map { it.key }.sorted(), plan.keep.map { it.key }.sorted(), "seed $seed keep")
            assertEquals(
                (previous.map { it.key }.toSet() - setKeys - keep.map { it.key }.toSet()).sorted(),
                plan.cancel.sorted(),
                "seed $seed cancel",
            )
            kept += keep.size
        }
        assertTrue(kept > 50, "too few kept alarms to mean anything: $kept")
    }

    @Test
    fun aSkippedTimeMovesForwardAndADoubledTimeIsTheFirst() {
        val london = TimeZone.of("Europe/London")

        fun at(
            date: String,
            time: String,
            dayStart: String = "00:00",
            offset: Int = 0,
        ) = Reminders
            .startOf(
                kotlinx.datetime.LocalDate.parse(date),
                kotlinx.datetime.LocalTime.parse(time),
                offset,
                kotlinx.datetime.LocalTime.parse(dayStart),
                london,
            ).toString()

        assertEquals("2027-03-28T01:30:00Z", at("2027-03-28", "01:30"))
        assertEquals("2027-10-31T00:30:00Z", at("2027-10-31", "01:30"))
        // day start 02:00: 01:30 on the 30th's line is the night of the 31st, in the overlap
        assertEquals("2027-10-31T00:30:00Z", at("2027-10-30", "01:30", "02:00"))
        // "+1 day" across the spring gap
        assertEquals("2027-03-28T08:00:00Z", at("2027-03-27", "09:00", offset = 1))
        // exactly the day start belongs to the day itself
        assertEquals("2027-06-01T01:00:00Z", at("2027-06-01", "02:00", "02:00"))
    }
}
