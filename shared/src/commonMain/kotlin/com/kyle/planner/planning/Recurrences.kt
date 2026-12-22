package com.kyle.planner.planning

import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Which days a schedule's rule puts a line on. TimesPerWeek matches every day (the quota is tracked in stats). */
object Recurrences {
    const val DAYS_PER_WEEK = 7

    fun occursOn(
        schedule: Schedule,
        date: LocalDate,
    ): Boolean {
        val inRange = date >= schedule.startDate && schedule.endDate.let { it == null || date <= it }
        return !schedule.deleted && schedule.isActive && inRange && matches(schedule.rule, date)
    }

    fun datesBetween(
        schedule: Schedule,
        from: LocalDate,
        to: LocalDate,
    ): List<LocalDate> = from.datesTo(to).filter { occursOn(schedule, it) }

    private fun matches(
        rule: Recurrence,
        date: LocalDate,
    ): Boolean =
        when (rule) {
            Recurrence.Daily -> true
            is Recurrence.Weekdays -> date.dayOfWeek in rule.days
            is Recurrence.EveryNDays -> rule.n >= 1 && rule.anchor.daysUntil(date).mod(rule.n) == 0
            is Recurrence.TimesPerWeek -> true
        }
}

/** Monday of this date's ISO week (D5). */
fun LocalDate.isoWeekStart(): LocalDate = minus(dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)

/** Sunday of this date's ISO week. */
fun LocalDate.isoWeekEnd(): LocalDate = isoWeekStart().plus(Recurrences.DAYS_PER_WEEK - 1, DateTimeUnit.DAY)

/** Every date from this one to [end], inclusive. */
fun LocalDate.datesTo(end: LocalDate): List<LocalDate> =
    generateSequence(this) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= end }.toList()
