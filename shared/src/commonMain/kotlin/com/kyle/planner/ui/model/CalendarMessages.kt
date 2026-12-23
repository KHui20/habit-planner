package com.kyle.planner.ui.model

import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate

/** Snackbar texts of the calendar. */
object CalendarMessages {
    fun onePerDay(
        title: String,
        date: LocalDate,
    ): String = "“$title” is already on ${Dates.shortDate(date)} (one a day)"

    /** A ticked or skipped line was dragged to another day. */
    fun notOpen(status: OccurrenceStatus): String {
        val undo = if (status == OccurrenceStatus.DONE) "Untick" else "Unskip"
        return "$undo it first; only open items move to another day"
    }
}
