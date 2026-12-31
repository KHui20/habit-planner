package com.kyle.planner.domain

import kotlinx.datetime.LocalDate

data class Schedule(
    val id: String,
    val itemId: String,
    val rule: Recurrence,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val deleted: Boolean = false,
    /** What the days of this period have instead of the item's values. */
    val values: SeriesValues = SeriesValues.NONE,
) {
    val isActive: Boolean get() = endDate == null || endDate >= startDate

    fun validationError(): String? = if (isActive) rule.validationError() else "endDate $endDate is before startDate $startDate"
}
