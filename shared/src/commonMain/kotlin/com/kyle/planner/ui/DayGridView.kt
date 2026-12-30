@file:OptIn(ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.CalendarRange
import com.kyle.planner.planning.DayPlan
import com.kyle.planner.ui.model.Dates
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * The calendar's Day view (D68): the time grid of Week view with one column, a tick box on every line and, on today, the
 * Missed tasks under the all-day lines. The timer, move to tomorrow, the row menu and the cascade switch are in the
 * list only; a drag follows the day's cascade setting.
 */
@Composable
internal fun CalendarDayView(
    host: DayHost,
    date: LocalDate,
    onDate: (LocalDate) -> Unit,
    onMissed: (LocalDate) -> Unit,
    layout: CalendarLayout,
) {
    val options = LocalViewOptions.current
    val withDeleted = options.showDeleted
    val range by rememberFlow<CalendarRange?>(null, host.env, date, withDeleted) {
        host.env.planning.calendar
            .observe(date, date, withDeleted)
    }
    // only for today's Missed
    val plan by rememberFlow<DayPlan?>(null, host.env, date) {
        host.env.planning.days
            .observeDay(date)
    }
    val add = { start: LocalTime?, minutes: Int? ->
        host.dialog(addDialog(date, start, minutes))
    }
    val tick = { line: CalendarLine, done: Boolean -> tickLine(host, line, done) }
    Column(Modifier.fillMaxSize()) {
        // in a short wide layout the day's title is in the calendar's own row
        if (layout != CalendarLayout.SHORT_WIDE) DayBar(host, date, onDate) { host.dialog(it) }
        Box(Modifier.weight(1f)) {
            // while another day is still loading, the one before is not drawn as this one
            range?.takeIf { it.days.single().date == date }?.let { shown ->
                val actions = weekActions(host, openDay = {}, add = { _, start, minutes -> add(start, minutes) }, tick = tick)
                WeekView(shown.hiding(options), date, actions, layout.short) {
                    MissedChips(host, plan?.takeIf { it.date == date }?.missed.orEmpty(), onMissed, tick)
                }
            }
            FloatingActionButton(
                onClick = { add(null, null) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag(UiTags.FAB),
            ) { Icon(PlannerIcons.add, "Add on ${Dates.longDate(date)}") }
        }
    }
}

private fun tickLine(
    host: DayHost,
    line: CalendarLine,
    done: Boolean,
) = host.actions.run {
    val status = if (done) OccurrenceStatus.DONE else OccurrenceStatus.OPEN
    host.env.planning.days
        .setStatus(line.item.id, line.occurrence.date, status)
}
