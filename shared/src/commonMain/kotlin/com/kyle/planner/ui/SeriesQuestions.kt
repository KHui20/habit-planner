package com.kyle.planner.ui

import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.planning.PlanningData
import com.kyle.planner.planning.SeriesScope
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.ReminderMessages
import com.kyle.planner.ui.model.TrashMessages
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

private const val NOTHING_TO_CHANGE = "There is nothing on that day to change"

/** How a dragged line is set on the day it was dragged on. */
internal typealias Placing = (PlanningData) -> List<Occurrence>

/** A repeating item as the question about it needs it: seen on [date], where [onDay] says it has a line. */
internal data class SeriesTarget(
    val itemId: String,
    val title: String,
    val date: LocalDate,
    val onDay: Boolean = true,
)

/**
 * Asks which days [change] is for and applies it; [place] is how a dragged line is set on its own day, [applied] runs
 * afterwards and [cancel] when the question is dropped.
 */
internal fun askChange(
    env: AppEnv,
    actions: UiActions,
    target: SeriesTarget,
    change: SeriesValues,
    prompt: WhichDaysPrompt,
    place: Placing? = null,
    applied: () -> Unit = {},
    cancel: () -> Unit = {},
) {
    actions.ask(
        SeriesQuestion(prompt, { scope ->
            if (env.planning.seriesEdits.change(target.itemId, target.date, scope, change, place)) {
                applied()
            } else {
                actions.say(NOTHING_TO_CHANGE)
            }
        }, cancel),
    )
}

/** A new time frame for a line, from "Edit time", a drag or the item page; asks only if something differs. */
internal fun askTime(
    env: AppEnv,
    actions: UiActions,
    target: SeriesTarget,
    old: Pair<LocalTime?, Int?>,
    new: Pair<LocalTime?, Int?>,
    place: Placing? = null,
) {
    val start = old.first != new.first
    val length = old.second != new.second
    if (!start && !length) return
    val change = SeriesValues(start = Pinned(new.first).takeIf { start }, minutes = Pinned(new.second).takeIf { length })
    val (title, text, kept) =
        when {
            start && length -> Triple("Change time", ::frameText, "time and length")
            start -> Triple("Change start time", ::startText, "time")
            else -> Triple("Change length", ::lengthText, "length")
        }
    val subtitle = "${target.title}: ${text(old)} → ${text(new)}"
    val prompt = changePrompt(target, title, subtitle, "Every day; ticked days keep their $kept")
    askChange(env, actions, target, change, prompt, place)
}

private fun startText(frame: Pair<LocalTime?, Int?>): String = frame.first?.let { Format.time(it) } ?: "no time"

private fun lengthText(frame: Pair<LocalTime?, Int?>): String = frame.second?.let { "$it min" } ?: "none"

private fun frameText(frame: Pair<LocalTime?, Int?>): String =
    Format.timeRange(frame.first, frame.second) ?: frame.second?.let { "$it min" } ?: "no time"

/** A new name or new notes; [cancel] runs when the question is dropped. */
internal fun askText(
    env: AppEnv,
    actions: UiActions,
    target: SeriesTarget,
    change: SeriesValues,
    cancel: () -> Unit,
) {
    val prompt =
        if (change.title != null) {
            changePrompt(target, "Change name", "${target.title} → ${change.title}")
        } else {
            changePrompt(target, "Change notes", target.title)
        }
    askChange(env, actions, target, change, prompt, cancel = cancel)
}

internal fun askReminder(
    env: AppEnv,
    actions: UiActions,
    target: SeriesTarget,
    minutes: Pair<Int?, Int?>,
    applied: () -> Unit,
) {
    val (old, new) = minutes
    if (old == new) return
    val subtitle = "${target.title}: ${ReminderMessages.setting(old)} → ${ReminderMessages.setting(new)}"
    val prompt = changePrompt(target, "Change reminder", subtitle)
    askChange(env, actions, target, SeriesValues(reminder = Pinned(new)), prompt, applied = applied)
}

internal fun askTarget(
    env: AppEnv,
    actions: UiActions,
    target: SeriesTarget,
    old: Int?,
    new: Int?,
) {
    if (old == new) return
    val subtitle = "${target.title}: ${lengthText(null to old)} → ${lengthText(null to new)}"
    val prompt = changePrompt(target, "Change timer target", subtitle)
    askChange(env, actions, target, SeriesValues(target = Pinned(new)), prompt)
}

/** A new Repeat setting: from that day on, or for the whole series. */
internal fun askRule(
    env: AppEnv,
    actions: UiActions,
    target: SeriesTarget,
    old: Recurrence?,
    new: Recurrence?,
) {
    if (Format.repeat(old) == Format.repeat(new)) return
    val choices =
        listOf(
            DayChoice(SeriesScope.THIS_AND_FOLLOWING, TrashMessages.onwards(target.date)),
            DayChoice(SeriesScope.ALL, "Every day; ticked days stay"),
        )
    val prompt = WhichDaysPrompt("Change repeat", "${Format.repeat(old)} → ${Format.repeat(new)}", choices, "Apply")
    actions.ask(SeriesQuestion(prompt, { env.planning.seriesEdits.setRule(target.itemId, target.date, it, new) }))
}

private fun changePrompt(
    target: SeriesTarget,
    title: String,
    subtitle: String,
    every: String = "Every day",
): WhichDaysPrompt {
    val choices =
        listOfNotNull(
            DayChoice(SeriesScope.THIS_ONE, TrashMessages.onlyThisOne(target.date)).takeIf { target.onDay },
            DayChoice(SeriesScope.THIS_AND_FOLLOWING, TrashMessages.onwards(target.date)),
            DayChoice(SeriesScope.ALL, every),
        )
    return WhichDaysPrompt(title, subtitle, choices, "Apply")
}
