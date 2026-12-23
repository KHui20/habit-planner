package com.kyle.planner.ui.model

import com.kyle.planner.planning.datesTo
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

/** Date labels for the UI (English, Monday-first). */
object Dates {
    private const val WEEK = 7
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val MONTHS_LONG =
        listOf(
            "January",
            "February",
            "March",
            "April",
            "May",
            "June",
            "July",
            "August",
            "September",
            "October",
            "November",
            "December",
        )
    private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val DAYS_LONG = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    /** "Yesterday", "Today", "Tomorrow", else the short date. */
    fun dayTitle(
        date: LocalDate,
        today: LocalDate,
    ): String =
        when (today.daysUntil(date)) {
            -1 -> "Yesterday"
            0 -> "Today"
            1 -> "Tomorrow"
            else -> shortDate(date)
        }

    /** "Mon, Dec 22". */
    fun shortDate(date: LocalDate): String = "${dayShort(date.dayOfWeek)}, ${MONTHS[date.month.ordinal]} ${date.day}"

    /** "Monday, December 22, 2026". */
    fun longDate(date: LocalDate): String =
        "${DAYS_LONG[date.dayOfWeek.isoDayNumber - 1]}, ${MONTHS_LONG[date.month.ordinal]} ${date.day}, ${date.year}"

    fun dayShort(day: DayOfWeek): String = DAYS[day.isoDayNumber - 1]

    fun dayLetter(day: DayOfWeek): String = dayShort(day).take(2)

    fun monthTitle(date: LocalDate): String = "${MONTHS_LONG[date.month.ordinal]} ${date.year}"

    /** "Dec 21". */
    fun monthDay(date: LocalDate): String = "${MONTHS[date.month.ordinal]} ${date.day}"

    /** "Dec 2026". */
    fun monthShortTitle(date: LocalDate): String = "${MONTHS[date.month.ordinal]} ${date.year}"

    /** "Dec 21 – 27", or "Nov 30 – Dec 6" when the week spans two months. */
    fun weekTitle(monday: LocalDate): String {
        val sunday = monday.plus(WEEK - 1, DateTimeUnit.DAY)
        val end = if (sunday.month == monday.month) "${sunday.day}" else "${MONTHS[sunday.month.ordinal]} ${sunday.day}"
        return "${MONTHS[monday.month.ordinal]} ${monday.day} – $end"
    }

    /** The weeks (Monday first) of [month]'s grid; days outside the month are null. */
    fun monthGrid(month: LocalDate): List<List<LocalDate?>> {
        val first = LocalDate(month.year, month.month, 1)
        val next = first.plus(1, DateTimeUnit.MONTH)
        val days = first.datesTo(next.plus(-1, DateTimeUnit.DAY))
        val lead = List<LocalDate?>(first.dayOfWeek.isoDayNumber - 1) { null }
        return (lead + days).chunked(WEEK).map { row -> row + List<LocalDate?>(WEEK - row.size) { null } }
    }
}
