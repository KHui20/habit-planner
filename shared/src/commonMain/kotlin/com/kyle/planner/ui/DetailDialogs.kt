package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import com.kyle.planner.planning.ItemDetail
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Input
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.ReminderMessages
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.TrashMessages
import kotlinx.datetime.LocalDate

/** Every dialog of the item page. */
@Composable
fun DetailDialogs(
    env: AppEnv,
    d: ItemDetail,
    date: LocalDate,
    dialog: DetailDialog?,
    phone: ReminderPlatform?,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    val item = d.item
    when (dialog) {
        null -> Unit
        DetailDialog.Reminder ->
            ReminderDialog(item.reminderMinutesBefore, { minutes ->
                actions.run { env.planner.items.update(item.id) { it.copy(reminderMinutesBefore = minutes) } }
                // asked on first use; the reminder is saved whatever the answer
                if (minutes != null) {
                    phone?.requestNotifications { allowed -> if (!allowed) actions.say(ReminderMessages.NOTIFICATIONS_OFF) }
                }
            }, onDismiss)
        DetailDialog.Repeat, DetailDialog.TimeFrame, DetailDialog.Target, DetailDialog.Due ->
            PropertyDialogs(env, d, date, dialog, onDismiss)
        DetailDialog.AddToDate ->
            DatePickDialog(date, { to ->
                actions.run {
                    val added = env.planning.backlog.addToDay(item.id, to)
                    actions.say(Messages.added(added != null, to))
                }
            }, onDismiss)
        DetailDialog.AddSubtask ->
            TextPromptDialog(PromptSpec.subtask(item.title), { title ->
                actions.run { Commands.addSubtask(env, item, title) }
            }, onDismiss)
        DetailDialog.DeleteRepeating -> SeriesDeleteDialog(env, item.id, item.title, date, onDismiss)
        is DetailDialog.Delete ->
            ConfirmDialog("Delete “${item.title}”?", TrashMessages.deleteItem(dialog.descendants), "Delete", {
                actions.run { env.planner.items.delete(item.id) }
            }, onDismiss)
    }
}

@Composable
private fun PropertyDialogs(
    env: AppEnv,
    d: ItemDetail,
    today: LocalDate,
    dialog: DetailDialog,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    val items = env.planner.items
    val item = d.item
    when (dialog) {
        DetailDialog.Repeat ->
            RepeatDialog(RepeatDraft.of(d.schedules.lastOrNull { it.endDate == null }?.rule), { repeat ->
                actions.run { Commands.setRepeat(env, item.id, repeat, env.planner.today()) }
            }, onDismiss)
        DetailDialog.TimeFrame ->
            TimeFrameDialog("Default time", item.defaultStartTime, item.defaultMinutes, { start, minutes ->
                actions.run { items.update(item.id) { it.copy(defaultStartTime = start, defaultMinutes = minutes) } }
            }, onDismiss)
        DetailDialog.Target ->
            TextPromptDialog(PromptSpec.minutes("Timer target", item.targetMinutes?.toString() ?: "", true), { text ->
                actions.run { items.update(item.id) { it.copy(targetMinutes = Input.parseMinutes(text)) } }
            }, onDismiss)
        DetailDialog.Due ->
            DatePickDialog(item.dueDate ?: today, { due ->
                actions.run { items.update(item.id) { it.copy(dueDate = due) } }
            }, onDismiss)
        else -> Unit
    }
}
