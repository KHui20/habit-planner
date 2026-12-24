package com.kyle.planner.ui.model

import kotlinx.datetime.LocalDate

/** Snackbar texts of the calendar. */
object CalendarMessages {
    fun onePerDay(
        title: String,
        date: LocalDate,
    ): String = "“$title” is already on ${Dates.shortDate(date)} (one a day)"

    /** A skipped line was dragged to another day. */
    const val SKIPPED = "Unskip it first; skipped items do not move to another day"
}
