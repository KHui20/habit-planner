package com.kyle.planner.domain

import kotlinx.datetime.LocalDate

data class Schedule(
    val id: String,
    val itemId: String,
    val rule: Recurrence,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val deleted: Boolean = false,
) {
    val isActive: Boolean get() = endDate == null || endDate >= startDate

    fun validationError(): String? = if (isActive) rule.validationError() else "endDate $endDate is before startDate $startDate"
}
