package com.kyle.planner.ui.model

import com.kyle.planner.ui.ExportResult
import kotlinx.datetime.LocalDate

/** The words of the time-log export. */
object ExportMessages {
    const val BACKWARDS = "The end date is before the start date"
    const val NOT_READ = "The time log could not be read, so nothing was exported"
    const val NO_TARGET = "No app on this phone can receive the file"
    const val FAILED = "The file could not be saved"

    /** "Mon, Dec 21, 2026". */
    fun date(date: LocalDate): String = "${Dates.shortDate(date)}, ${date.year}"

    fun nothingLogged(
        from: LocalDate,
        to: LocalDate,
    ): String = "No time logged from ${date(from)} to ${date(to)}, so there is nothing to export"

    /** Null when there is nothing to say: the share sheet or the cancelled dialog speaks for itself. */
    fun of(result: ExportResult): String? =
        when (result) {
            is ExportResult.Saved -> "Saved to ${result.path}"
            ExportResult.NoShareTarget -> NO_TARGET
            ExportResult.Failed -> FAILED
            ExportResult.Shared, ExportResult.Cancelled -> null
        }
}
