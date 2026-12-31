@file:OptIn(ExperimentalLayoutApi::class)

package com.kyle.planner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.TimeEntry
import com.kyle.planner.planning.ChildLine
import com.kyle.planner.planning.DayState
import com.kyle.planner.planning.HistoryDay
import com.kyle.planner.planning.ItemDetail
import com.kyle.planner.planning.Streak
import com.kyle.planner.planning.StreakUnit
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.ReminderMessages
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlin.time.Duration

private const val HISTORY_DAYS = 14
private const val HISTORY_CELL = 40
private val PRIORITIES = listOf(0, 1, 2, 3)

/** "Details": repeat, default time, reminder, timer target, due date and priority. */
@Composable
internal fun Properties(
    env: AppEnv,
    d: ItemDetail,
    date: LocalDate,
    onDialog: (DetailDialog) -> Unit,
) {
    val item = d.shown
    val actions = LocalActions.current
    SectionHeader("Details", inset = false)
    val rule = d.ruleOn(date)
    Property("Repeat", Format.repeat(rule), UiTags.option("repeat")) { onDialog(DetailDialog.Repeat) }
    val time = Format.timeRange(item.defaultStartTime, item.defaultMinutes) ?: item.defaultMinutes?.let { "$it min" } ?: "None"
    Property("Default time", time, UiTags.option("default_time")) { onDialog(DetailDialog.TimeFrame) }
    val reminder = ReminderMessages.setting(item.reminderMinutesBefore)
    Property("Reminder", reminder, UiTags.option("reminder")) { onDialog(DetailDialog.Reminder) }
    Property("Timer target", item.targetMinutes?.let { "$it min" } ?: "None", UiTags.option("target")) {
        onDialog(DetailDialog.Target)
    }
    Property("Due", item.dueDate?.let { Dates.shortDate(it) } ?: "None", UiTags.option("due")) { onDialog(DetailDialog.Due) }
    Text("Priority", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PRIORITIES.forEach { p ->
            FilterChip(
                selected = item.priority == p,
                onClick = { actions.run { env.planner.items.update(item.id) { it.copy(priority = p) } } },
                label = { Text(Format.priority(p) ?: "None") },
            )
        }
    }
}

/** The Repeat setting seen from [date]: that of the period it is in, else the open one. */
internal fun ItemDetail.ruleOn(date: LocalDate): Recurrence? {
    val period = schedules.firstOrNull { date >= it.startDate && it.endDate.let { end -> end == null || date <= end } }
    return (period ?: schedules.lastOrNull { it.endDate == null })?.rule
}

@Composable
private fun Property(
    label: String,
    value: String,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(onClickLabel = "Change " + label.lowercase(), onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The subtask list with its own tick boxes and a "+ Subtask" button. */
@Composable
internal fun Subtasks(
    env: AppEnv,
    d: ItemDetail,
    date: LocalDate,
    onOpen: (String) -> Unit,
    onDialog: (DetailDialog) -> Unit,
) {
    val actions = LocalActions.current
    val progress = Format.progress(d.progress) ?: ""
    SectionHeader("Subtasks $progress".trim(), inset = false) {
        TextButton(onClick = { onDialog(DetailDialog.AddSubtask) }, modifier = Modifier.testTag(UiTags.ADD_SUBTASK)) {
            Text("+ Subtask")
        }
    }
    if (d.children.isEmpty()) {
        Text("None yet", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    d.children.forEach { child -> SubtaskRow(env, child, date, actions, onOpen) }
}

@Composable
private fun SubtaskRow(
    env: AppEnv,
    child: ChildLine,
    date: LocalDate,
    actions: UiActions,
    onOpen: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = child.done,
            onCheckedChange = { done -> actions.run { setDone(env, child.item, date, done) } },
            modifier = Modifier.testTag(RowTags.check(child.item.id)).semantics { contentDescription = "Done: ${child.item.title}" },
        )
        Column(Modifier.weight(1f).clickable(onClickLabel = "Open details") { onOpen(child.item.id) }.padding(8.dp)) {
            Text(child.item.title, style = MaterialTheme.typography.bodyLarge)
            Format.progress(child.progress)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** A subtask's checkbox: however many lines it changes, one Undo takes it back. */
internal suspend fun setDone(
    env: AppEnv,
    item: Item,
    date: LocalDate,
    done: Boolean,
) = env.planner.writer.asOneStep { setDoneLines(env, item, date, done) }

/**
 * Ticking marks the line done on [date]. Unticking reopens every done day of a task, but only [date] for a habit
 * (a habit's other days are separate lines).
 */
private suspend fun setDoneLines(
    env: AppEnv,
    item: Item,
    date: LocalDate,
    done: Boolean,
) {
    val days = env.planning.days
    if (done) {
        days.setStatus(item.id, date, OccurrenceStatus.DONE)
        return
    }
    val doneDays =
        env.planner.occurrences
            .observeForItem(item.id)
            .first()
            // a deleted day keeps its tick: it is not on any day, and Restore gives it back as it was
            .filter { !it.removed && it.status == OccurrenceStatus.DONE && (item.kind == ItemKind.TASK || it.date == date) }
            .map { it.date }
    doneDays.forEach { days.setStatus(item.id, it, OccurrenceStatus.OPEN) }
    // a task that is done only because an import said so has no done day to reopen
    env.planner.items.update(item.id) { if (it.doneOverride == true) it.copy(doneOverride = false) else it }
}

/** "Time and streak" and the "Last 14 days" strip. */
@Composable
internal fun TimeAndHistory(
    env: AppEnv,
    d: ItemDetail,
    date: LocalDate,
) {
    val id = d.item.id
    val entries by rememberFlow<List<TimeEntry>>(emptyList(), env) { env.planner.timeEntries.observeAll() }
    val history by rememberFlow<List<HistoryDay>>(emptyList(), env, id) { env.planning.backlog.observeHistory(id, HISTORY_DAYS) }
    val streaks by rememberFlow<Map<String, Streak>>(emptyMap(), env) { env.planning.stats.observeStreaks() }
    val mine = entries.filter { it.occurrenceId.startsWith("$id:") }
    val now by rememberNow(env, mine.any { it.running })
    val dayId = OccurrenceId.of(id, date)
    val onDay = mine.filter { it.occurrenceId == dayId }.fold(Duration.ZERO) { sum, e -> sum + e.duration(now) }
    val total = mine.fold(Duration.ZERO) { sum, e -> sum + e.duration(now) }
    SectionHeader("Time and streak", inset = false)
    Property("On " + Dates.shortDate(date), Format.minutes(onDay.inWholeMinutes), UiTags.option("logged_day")) {}
    Property("All time", Format.minutes(total.inWholeMinutes), UiTags.option("logged_total")) {}
    streaks[id]?.let { s ->
        val unit = if (s.unit == StreakUnit.WEEKS) "week" else "day"
        Property("Streak", "${s.count} $unit" + (if (s.count == 1) "" else "s"), UiTags.option("streak")) {}
    }
    SectionHeader("Last 14 days", inset = false)
    HistoryStrip(history)
}

@Composable
private fun HistoryStrip(history: List<HistoryDay>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        history.forEach { day ->
            val (mark, color) = stateMark(day.state)
            val label = Dates.shortDate(day.date) + ": " + day.state.name.lowercase()
            Surface(
                modifier = Modifier.size(HISTORY_CELL.dp).semantics { contentDescription = label },
                shape =
                    androidx.compose.foundation.shape
                        .RoundedCornerShape(6.dp),
                color = color,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(day.date.day.toString(), style = MaterialTheme.typography.labelSmall)
                        Text(mark, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    Text(
        "✓ done · – skipped · ✗ missed · → moved",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun stateMark(state: DayState): Pair<String, Color> {
    val c = MaterialTheme.colorScheme
    return when (state) {
        DayState.DONE -> "✓" to c.primaryContainer
        DayState.SKIPPED -> "–" to c.surfaceVariant
        DayState.MISSED -> "✗" to c.errorContainer
        DayState.MOVED -> "→" to c.surfaceVariant
        DayState.OPEN -> "○" to c.secondaryContainer
        DayState.NONE -> "" to Color.Transparent
    }
}
