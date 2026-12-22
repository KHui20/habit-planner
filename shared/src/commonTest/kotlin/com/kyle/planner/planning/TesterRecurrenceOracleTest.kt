package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private const val SEED = 20261222

/** 2026 is a 53-week ISO year, so this window crosses month, year and W53 -> W01. */
private val FIRST = LocalDate(2026, 11, 20)
private const val DAYS = 70

private fun day(offset: Int) = FIRST.plus(offset, DateTimeUnit.DAY)

private val window = (0 until DAYS).map(::day)

/** ISO day number (Monday = 1) from the epoch day alone: 1970-01-01 was a Thursday. */
private fun isoDay(date: LocalDate): Int = (date.toEpochDays() + 3).mod(7L).toInt() + 1

/** Brute-force reading of a schedule, written from behaviour-rules section 2 and not from the production code. */
private fun referenceOccurs(
    s: Schedule,
    date: LocalDate,
): Boolean {
    val epoch = date.toEpochDays()
    if (s.deleted || epoch < s.startDate.toEpochDays()) return false
    val end = s.endDate
    if (end != null && (end.toEpochDays() < s.startDate.toEpochDays() || epoch > end.toEpochDays())) return false
    return when (val rule = s.rule) {
        Recurrence.Daily -> true
        is Recurrence.Weekdays -> DayOfWeek(isoDay(date)) in rule.days
        is Recurrence.EveryNDays -> (epoch - rule.anchor.toEpochDays()).mod(rule.n.toLong()) == 0L
        is Recurrence.TimesPerWeek -> true
    }
}

private fun randomRule(random: Random): Recurrence =
    when (random.nextInt(4)) {
        0 -> Recurrence.Daily
        1 ->
            Recurrence.Weekdays(
                DayOfWeek.entries
                    .shuffled(random)
                    .take(random.nextInt(1, 8))
                    .toSet(),
            )
        2 -> Recurrence.EveryNDays(random.nextInt(1, 12), day(random.nextInt(-40, 90)))
        else -> Recurrence.TimesPerWeek(random.nextInt(1, 8))
    }

private fun randomSchedule(
    random: Random,
    id: String,
    itemId: String,
): Schedule {
    val start = day(random.nextInt(-20, DAYS))
    val end = if (random.nextInt(3) == 0) start.plus(random.nextInt(-3, 30), DateTimeUnit.DAY) else null
    return Schedule(id, itemId, randomRule(random), start, end, deleted = random.nextInt(8) == 0)
}

private fun dataOf(
    items: List<Item>,
    schedules: List<Schedule>,
    occurrences: List<Occurrence>,
) = PlanningData(
    items,
    emptyList(),
    schedules,
    occurrences,
    occurrences.filter { it.status == OccurrenceStatus.OPEN },
    occurrences.filter { it.status == OccurrenceStatus.DONE }.mapTo(LinkedHashSet()) { it.itemId },
    emptyList(),
    Settings(),
    emptyList(),
)

/** Tester (T-020): recurrence against a brute-force reference (behaviour-rules sections 1, 2 and D5, D9). */
class TesterRecurrenceOracleTest {
    @Test
    fun theReferenceKnowsItsWeekdays() {
        assertEquals(4, isoDay(LocalDate(1970, 1, 1)))
        assertEquals(1, isoDay(LocalDate(2026, 12, 28)))
        assertEquals(7, isoDay(LocalDate(2027, 1, 3)))
    }

    @Test
    fun everyRuleMatchesTheReferenceOnEveryDay() {
        repeat(2_000) { n ->
            val random = Random(SEED + n)
            val schedule = randomSchedule(random, "s", "i")
            val expected = window.filter { referenceOccurs(schedule, it) }
            assertEquals(expected, window.filter { Recurrences.occursOn(schedule, it) }, "seed ${SEED + n}: $schedule")
            assertEquals(expected, Recurrences.datesBetween(schedule, window.first(), window.last()), "seed ${SEED + n}")
        }
    }

    @Test
    fun aDayShowsOneLinePerScheduledItemAndStoredLinesOverrideTheRule() {
        repeat(300) { n ->
            val random = Random(SEED * 3 + n)
            val items = List(4) { Item("i$it", ItemKind.HABIT, "H$it") }
            // a rule split into "until the day before" + "from" is how the repeat dialog changes a rule
            val schedules =
                items.flatMap { item ->
                    val split = day(random.nextInt(10, DAYS - 10))
                    listOf(
                        Schedule("a-${item.id}", item.id, randomRule(random), day(-5), split.plus(-1, DateTimeUnit.DAY)),
                        Schedule("b-${item.id}", item.id, randomRule(random), split),
                    )
                }
            val stored =
                List(25) {
                    Occurrence(items.random(random).id, window.random(random), OccurrenceStatus.entries.random(random))
                }.distinctBy { it.id }
            val data = dataOf(items, schedules, stored)
            for (date in window) {
                val expected =
                    items
                        .filter { item ->
                            schedules.any { it.itemId == item.id && referenceOccurs(it, date) } ||
                                stored.any { it.itemId == item.id && it.date == date }
                        }.map { it.id }
                        .sorted()
                val entries = Entries.on(data, date)
                assertEquals(expected, entries.map { it.item.id }.sorted(), "seed $n $date")
                for (entry in entries) {
                    val row = stored.firstOrNull { it.itemId == entry.item.id && it.date == date }
                    assertEquals(row != null, entry.stored)
                    assertEquals(row?.status ?: OccurrenceStatus.OPEN, entry.occurrence.status)
                }
            }
        }
    }

    @Test
    fun aTimesPerWeekHabitCountsItsWeekFromMondayAndIsNeverShownAsMissed() {
        val item = Item("q", ItemKind.HABIT, "Lift")
        val schedule = Schedule("s", "q", Recurrence.TimesPerWeek(2), LocalDate(2026, 12, 1))
        val done = listOf(LocalDate(2026, 12, 27), LocalDate(2026, 12, 28), LocalDate(2027, 1, 3))
        val data = dataOf(listOf(item), listOf(schedule), done.map { Occurrence("q", it, OccurrenceStatus.DONE) })
        assertEquals(1, Stats.doneInWeek(data, "q", LocalDate(2026, 12, 21)), "Sunday Dec 27 closes that week")
        assertEquals(2, Stats.doneInWeek(data, "q", LocalDate(2026, 12, 31)), "Mon Dec 28 and Sun Jan 3: one week across the year")
        assertEquals(0, Stats.doneInWeek(data, "q", LocalDate(2027, 1, 4)))
        val past = LocalDate(2026, 12, 22)
        val line = DayPlanner.plan(data, past, LocalDate(2026, 12, 31), Instant.fromEpochMilliseconds(0)).lines.single()
        assertEquals(false, line.missed)
        assertEquals(Quota(1, 2), line.quota)
    }
}
