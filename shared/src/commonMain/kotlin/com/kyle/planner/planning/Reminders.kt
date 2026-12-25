package com.kyle.planner.planning

import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.time.LogicalDay
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** One reminder that has to ring: a line (item and day) and the instant. */
data class Reminder(
    val itemId: String,
    val date: LocalDate,
    val fireAt: Instant,
) {
    /** One alarm per line. */
    val key: String get() = OccurrenceId.of(itemId, date)

    /** For the platform's list of the alarms it has set. */
    fun encode(): String = "$key$SEPARATOR${fireAt.toEpochMilliseconds()}"

    companion object {
        private const val SEPARATOR = '|'

        fun decodeOrNull(text: String): Reminder? {
            val line = OccurrenceId.parseOrNull(text.substringBeforeLast(SEPARATOR))
            val millis = text.substringAfterLast(SEPARATOR, "").toLongOrNull()
            if (line == null || millis == null) return null
            return Reminder(line.first, line.second, Instant.fromEpochMilliseconds(millis))
        }
    }
}

/**
 * What to do with the alarms: [set] each of the upcoming ones (again: an alarm may have been lost), [cancel] the keys
 * that no longer stand for anything, and leave [keep] alone (due now, perhaps not delivered yet).
 */
data class AlarmPlan(
    val set: List<Reminder>,
    val cancel: List<String>,
    val keep: List<Reminder>,
)

/**
 * Which alarms should exist, decided from a [PlanningData] snapshot alone (nothing is stored or written). A line
 * reminds if its item has a reminder and is not archived, and the line is on that day, still open, and has a start
 * time: ticked, skipped, moved-away and removed lines, and the lines of deleted items, do not. It does not matter
 * whether the line is stored or only projected from a repeat rule. Hiding a project's task list on the Plan tab is a
 * view choice and changes nothing here: the lines are still on Today.
 */
object Reminders {
    /** Alarms set at once; far under Android's limit of 500. Every one that fires tops the list up. */
    const val MAX_ALARMS = 100

    /** Lines this far back can still have a start ahead: pushed past their day's end ("+1 day" and more). */
    const val DAYS_BACK = 7

    /** How far ahead alarms are set. A daily top-up (see [ReminderService]) moves the window on. */
    const val DAYS_AHEAD = 30

    /** An alarm delivered later than this after its instant is stale and shows nothing. */
    val MAX_LATE = 12.hours

    /** The first and last day whose lines can matter at [now]. */
    fun window(
        settings: Settings,
        now: Instant,
        zone: TimeZone,
    ): Pair<LocalDate, LocalDate> {
        val today = LogicalDay.of(now, zone, settings.dayStart)
        return today.minus(DAYS_BACK, DateTimeUnit.DAY) to today.plus(DAYS_AHEAD, DateTimeUnit.DAY)
    }

    /**
     * When a line of the logical day [date] starting at [start] begins: a time before [dayStart] belongs to the next
     * calendar day (D14), and [dayOffset] days are added for a line pushed past the end. A time that a clock change
     * skips moves forward by the gap; a time that happens twice is the first one.
     */
    fun startOf(
        date: LocalDate,
        start: LocalTime,
        dayOffset: Int,
        dayStart: LocalTime,
        zone: TimeZone,
    ): Instant {
        val days = dayOffset + if (start < dayStart) 1 else 0
        return date.plus(days, DateTimeUnit.DAY).atTime(start).toInstant(zone)
    }

    private fun reminderOf(
        entry: PlanEntry,
        dayStart: LocalTime,
        zone: TimeZone,
    ): Reminder? {
        val line = entry.occurrence
        val before = entry.item.reminderMinutesBefore.takeUnless { entry.item.archived || entry.item.deleted }
        val start = line.plannedStart.takeIf { line.status == OccurrenceStatus.OPEN && !line.deleted }
        if (before == null || start == null) return null
        val at = startOf(entry.date, start, line.startDayOffset, dayStart, zone) - before.minutes
        return Reminder(entry.item.id, entry.date, at)
    }

    /** What the line of [itemId] on [date] reminds at, past or future; null if it does not remind. */
    fun on(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
        zone: TimeZone,
    ): Reminder? = Entries.of(data, itemId, date)?.let { reminderOf(it, data.settings.dayStart, zone) }

    /** The next [max] reminders after [now] (never a past one), soonest first. [data] must cover [window]. */
    fun upcoming(
        data: PlanningData,
        now: Instant,
        zone: TimeZone,
        max: Int = MAX_ALARMS,
    ): List<Reminder> {
        // only items that remind are walked through the days
        val reminding = data.copy(items = data.items.filter { it.reminderMinutesBefore != null })
        if (reminding.items.isEmpty()) return emptyList()
        val (from, to) = window(data.settings, now, zone)
        return from
            .datesTo(to)
            .flatMap { date -> Entries.on(reminding, date).mapNotNull { reminderOf(it, data.settings.dayStart, zone) } }
            .filter { it.fireAt > now }
            .sortedWith(compareBy({ it.fireAt }, { it.key }))
            .take(max)
    }

    /**
     * From the alarms set before ([previous]) to the ones that should exist at [now]. Nothing past is ever set; an
     * alarm that has just come due and still stands for its line is left pending rather than cancelled.
     */
    fun plan(
        previous: List<Reminder>,
        data: PlanningData,
        now: Instant,
        zone: TimeZone,
    ): AlarmPlan {
        val set = upcoming(data, now, zone)
        val setKeys = set.mapTo(mutableSetOf()) { it.key }
        val (from, to) = window(data.settings, now, zone)
        val keep =
            previous.filter {
                it.key !in setKeys &&
                    it.fireAt <= now &&
                    now - it.fireAt <= MAX_LATE &&
                    it.date in from..to &&
                    on(data, it.itemId, it.date, zone)?.fireAt == it.fireAt
            }
        val kept = keep.mapTo(mutableSetOf()) { it.key }
        val cancel = previous.map { it.key }.distinct().filter { it !in setKeys && it !in kept }
        return AlarmPlan(set, cancel, keep)
    }
}
