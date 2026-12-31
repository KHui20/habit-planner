package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.QuickAddDraft
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

private const val WEEK = 7

/** Dialogs that act on one line: Move to date…, Edit time…, Copy to…, Log time…. */
@Composable
fun LineDialogs(
    host: DayHost,
    dialog: TodayDialog,
    onDismiss: () -> Unit,
) {
    val p = host.env.planning
    val actions = host.actions
    when (dialog) {
        is TodayDialog.MoveTo -> {
            val line = dialog.line
            val from = line.occurrence.date
            DatePickDialog(from.plus(1, DateTimeUnit.DAY), { to ->
                actions.run { actions.say(Messages.moved(p.days.moveToDate(line.item.id, from, to), to)) }
            }, onDismiss)
        }
        is TodayDialog.CopyTo -> {
            val line = dialog.line
            DatePickDialog(line.occurrence.date.plus(1, DateTimeUnit.DAY), { to ->
                actions.run {
                    val added = Commands.copyTo(host.env, line, to)
                    actions.say((if (added) "Copied to " else "Already on ") + Dates.shortDate(to))
                }
            }, onDismiss)
        }
        is TodayDialog.EditTime -> {
            val line = dialog.line
            TimeFrameDialog("Time for “${line.item.title}”", line.start, line.minutes, { start, minutes ->
                if (line.repeats) {
                    val target = SeriesTarget(line.item.id, line.item.title, line.occurrence.date)
                    askTime(host.env, actions, target, line.start to line.minutes, start to minutes)
                } else {
                    actions.run { p.timeline.setTimeFrame(line.item.id, line.occurrence.date, start, minutes) }
                }
            }, onDismiss)
        }
        is TodayDialog.LogTime -> {
            val line = dialog.line
            TextPromptDialog(PromptSpec.minutes("Log time on “${line.item.title}”"), { text ->
                actions.run { Commands.logTime(host.env, line.item.id, line.occurrence.date, text.trim().toInt()) }
            }, onDismiss)
        }
        else -> Unit
    }
}

/** Dialogs of the day itself: pick a date, Copy day to…, Copy week to…, and the quick add sheet. */
@Composable
fun DayDialogs(
    host: DayHost,
    date: LocalDate,
    dialog: TodayDialog,
    onShow: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = host.env.planning
    val actions = host.actions
    when (dialog) {
        TodayDialog.PickDay -> DatePickDialog(date, onShow, onDismiss)
        TodayDialog.CopyDay ->
            DatePickDialog(date.plus(1, DateTimeUnit.DAY), { to ->
                actions.run { actions.say(copiedMessage(p.copy.copyDay(date, to).size, Dates.shortDate(to))) }
            }, onDismiss)
        TodayDialog.CopyWeek ->
            DatePickDialog(date.plus(WEEK, DateTimeUnit.DAY), { to ->
                actions.run { actions.say(copiedMessage(p.copy.copyWeek(date, to).size, "the week of " + Dates.shortDate(to))) }
            }, onDismiss)
        is TodayDialog.QuickAdd -> {
            val projects by rememberFlow<List<Project>>(emptyList(), host.env) {
                host.env.planner.projects
                    .observeAll()
            }
            val on = dialog.date ?: date
            val fromPlan = { draft: QuickAddDraft -> host.dialog(TodayDialog.FromPlan(on, draft.startTime, draft.duration)) }
            QuickAddDialog("Add to " + Dates.dayTitle(on, host.today), dialog.draft, projects, { draft ->
                actions.run { Commands.quickAdd(host.env, draft, on) }
            }, onDismiss, fromPlan.takeIf { dialog.fromPlan })
        }
        is TodayDialog.FromPlan -> PlanPickDialog(host, dialog.date, dialog.start, dialog.minutes, onDismiss)
        else -> Unit
    }
}

/** The snackbar text after Copy day / Copy week. */
fun copiedMessage(
    count: Int,
    where: String,
): String =
    when (count) {
        0 -> "Nothing new to copy to $where"
        1 -> "Copied 1 item to $where"
        else -> "Copied $count items to $where"
    }
