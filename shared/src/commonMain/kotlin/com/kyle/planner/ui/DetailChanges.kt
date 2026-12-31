package com.kyle.planner.ui

import com.kyle.planner.planning.ItemDetail
import com.kyle.planner.planning.Series
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Input
import com.kyle.planner.ui.model.ReminderMessages
import com.kyle.planner.ui.model.RepeatDraft
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** What a change on this page asks about: null if the item has no Repeat setting as seen from [date]. */
internal fun ItemDetail.seriesTarget(date: LocalDate): SeriesTarget? =
    SeriesTarget(item.id, shown.title, date, onDay).takeIf { Series.repeatsOn(schedules, date) }

/**
 * The settings changed through the item page's dialogs, seen from [date]. A repeating item asks which days first (D70);
 * any other is written at once.
 */
internal class DetailChanges(
    private val env: AppEnv,
    private val actions: UiActions,
    private val d: ItemDetail,
    private val date: LocalDate,
) {
    private val item = d.shown
    private val items = env.planner.items
    private val repeating = d.seriesTarget(date)

    fun reminder(
        minutes: Int?,
        phone: ReminderPlatform?,
    ) {
        // permission is asked on first use; the reminder is saved whatever the answer
        val permission = {
            if (minutes != null) {
                phone?.requestNotifications { allowed -> if (!allowed) actions.say(ReminderMessages.NOTIFICATIONS_OFF) }
            }
            Unit
        }
        if (repeating != null) {
            askReminder(env, actions, repeating, item.reminderMinutesBefore to minutes, permission)
        } else {
            actions.run { items.update(item.id) { it.copy(reminderMinutesBefore = minutes) } }
            permission()
        }
    }

    fun repeat(draft: RepeatDraft) {
        if (repeating != null && draft.problem() == null) {
            askRule(env, actions, repeating, d.ruleOn(date), draft.rule(date))
        } else {
            actions.run { Commands.setRepeat(env, item.id, draft, env.planner.today()) }
        }
    }

    fun defaultTime(
        start: LocalTime?,
        minutes: Int?,
    ) {
        if (repeating != null) {
            askTime(env, actions, repeating, item.defaultStartTime to item.defaultMinutes, start to minutes)
        } else {
            actions.run { items.update(item.id) { it.copy(defaultStartTime = start, defaultMinutes = minutes) } }
        }
    }

    fun target(text: String) {
        if (repeating != null) {
            askTarget(env, actions, repeating, item.targetMinutes, Input.parseMinutes(text))
        } else {
            actions.run { items.update(item.id) { it.copy(targetMinutes = Input.parseMinutes(text)) } }
        }
    }
}
