package com.kyle.planner.planning

import com.kyle.planner.domain.Schedule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** Which days of a repeating item a choice applies to (D69, D70). */
enum class SeriesScope {
    THIS_ONE,
    THIS_AND_FOLLOWING,
    ALL,
}

/** Rules about a repeating item's schedules as a whole. */
object Series {
    /** Whether the item has a Repeat setting as seen from [date]: a rule that is open, or reaches [date]. */
    fun repeatsOn(
        schedules: List<Schedule>,
        date: LocalDate,
    ): Boolean = schedules.any { !it.deleted && it.reaches(date) }

    /**
     * The split of a series at [date]: those of [schedules] that reach it, as they are to be stored so that the last
     * day is the one before. One that starts on [date] or later is deleted whole.
     */
    fun endBefore(
        schedules: List<Schedule>,
        date: LocalDate,
    ): List<Schedule> =
        schedules
            .filter { !it.deleted && it.reaches(date) }
            .map { if (it.startDate >= date) it.copy(deleted = true) else it.copy(endDate = date.minus(1, DateTimeUnit.DAY)) }

    /**
     * [schedules] with the one running over [date] cut in two there. The later part keeps the id, so that what names
     * the series' end (a "this and following" delete) still finds it; the earlier part is new.
     */
    fun splitAt(
        schedules: List<Schedule>,
        date: LocalDate,
        newId: () -> String,
    ): List<Schedule> =
        schedules.filter { !it.deleted }.flatMap {
            if (it.startDate < date && it.reaches(date)) {
                listOf(it.copy(id = newId(), endDate = date.minus(1, DateTimeUnit.DAY)), it.copy(startDate = date))
            } else {
                listOf(it)
            }
        }

    private fun Schedule.reaches(date: LocalDate): Boolean = endDate.let { it == null || it >= date }
}
