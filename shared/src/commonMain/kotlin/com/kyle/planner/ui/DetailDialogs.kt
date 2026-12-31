package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import com.kyle.planner.planning.ItemDetail
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Messages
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
    val item = d.shown
    when (dialog) {
        null -> Unit
        DetailDialog.Reminder ->
            ReminderDialog(item.reminderMinutesBefore, { DetailChanges(env, actions, d, date).reminder(it, phone) }, onDismiss)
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
    val item = d.shown
    val changes = DetailChanges(env, actions, d, today)
    when (dialog) {
        DetailDialog.Repeat -> RepeatDialog(RepeatDraft.of(d.ruleOn(today)), changes::repeat, onDismiss)
        DetailDialog.TimeFrame ->
            TimeFrameDialog("Default time", item.defaultStartTime, item.defaultMinutes, changes::defaultTime, onDismiss)
        DetailDialog.Target ->
            TextPromptDialog(PromptSpec.minutes("Timer target", item.targetMinutes?.toString() ?: "", true), changes::target, onDismiss)
        DetailDialog.Due ->
            DatePickDialog(item.dueDate ?: today, { due ->
                actions.run { items.update(item.id) { it.copy(dueDate = due) } }
            }, onDismiss)
        else -> Unit
    }
}
