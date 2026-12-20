package com.kyle.planner.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

sealed interface Recurrence {
    data object Daily : Recurrence

    data class Weekdays(
        val days: Set<DayOfWeek>,
    ) : Recurrence

    data class EveryNDays(
        val n: Int,
        val anchor: LocalDate,
    ) : Recurrence

    data class TimesPerWeek(
        val n: Int,
    ) : Recurrence

    fun validationError(): String? =
        when (this) {
            is Weekdays -> if (days.isEmpty()) "Weekdays needs at least one day" else null
            is EveryNDays -> if (n < 1) "n must be >= 1, was $n" else null
            is TimesPerWeek -> if (n in 1..DAYS_PER_WEEK) null else "n must be 1..7, was $n"
            Daily -> null
        }

    companion object {
        const val DAYS_PER_WEEK = 7
    }
}
