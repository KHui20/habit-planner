package com.kyle.planner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.datetime.LocalDate

/** The calendar face of the Today tab. */
@Composable
internal fun CalendarPane(
    host: DayHost,
    view: CalendarView,
    date: LocalDate,
    onView: (CalendarView) -> Unit,
    onDate: (LocalDate) -> Unit,
    dialogOpen: Boolean,
    frame: CalendarFrame,
    onMissed: (LocalDate) -> Unit,
) {
    CalendarScreen(host, view, date, onView, onDate, dialogOpen, frame) {
        CalendarDayView(host, date, onDate, onMissed, frame.layout)
    }
}

/** The day's title and actions as part of a row, for a layout without the day's own bar. */
internal fun calendarDayBar(
    host: DayHost,
    date: LocalDate,
    onShow: (LocalDate) -> Unit,
): @Composable (Modifier) -> Unit =
    { modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                DayTitle(date, host.today, onShow, short = true) { host.dialog(TodayDialog.PickDay) }
            }
            DayMenu(date, host.today, onShow) { host.dialog(it.fromCalendar()) }
        }
    }

/** Quick add from the calendar also offers "From Plan list". */
private fun TodayDialog.fromCalendar(): TodayDialog = if (this is TodayDialog.QuickAdd) copy(fromPlan = true) else this
