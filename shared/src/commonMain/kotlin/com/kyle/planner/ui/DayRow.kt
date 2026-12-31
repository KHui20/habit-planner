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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.DayLine
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Messages
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.time.Instant

private const val INDENT = 20

/** One line of the day: drag handle, tick box, text and badges, and the timer / tomorrow / more buttons. */
@Composable
fun DayRow(
    host: DayHost,
    line: DayLine,
    depth: Int,
    now: Instant,
    handle: Modifier,
) {
    val date = line.occurrence.date
    Column {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(RowTags.row(line.item.id))
                    .clickable(onClickLabel = "Open details") { host.openItem(line.item.id, date) }
                    .padding(start = (depth * INDENT).dp, top = 2.dp, end = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(handle.testTag(RowTags.handle(line.item.id)).size(28.dp, 48.dp), contentAlignment = Alignment.Center) {
                Icon(
                    PlannerIcons.dragHandle,
                    "Reorder ${line.item.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Checkbox(
                checked = line.status == OccurrenceStatus.DONE,
                onCheckedChange = { done ->
                    val status = if (done) OccurrenceStatus.DONE else OccurrenceStatus.OPEN
                    host.actions.run {
                        host.env.planning.days
                            .setStatus(line.item.id, date, status)
                    }
                },
                modifier = Modifier.testTag(RowTags.check(line.item.id)).semantics { contentDescription = "Done: ${line.item.title}" },
                enabled = !line.readOnly,
            )
            RowText(line, now, Modifier.weight(1f))
            if (line.readOnly) {
                TextButton(onClick = {
                    host.actions.run {
                        if (!host.env.planning.days
                                .undoMove(line.item.id, date)
                        ) {
                            host.actions.say("Can't undo")
                        }
                    }
                }) { Text("Undo move") }
            } else {
                RowActions(host, line)
            }
        }
        HorizontalDivider(Modifier.padding(start = (depth * INDENT + 28).dp))
    }
}

@Composable
private fun RowText(
    line: DayLine,
    now: Instant,
    modifier: Modifier,
) {
    val done = line.status == OccurrenceStatus.DONE
    val faded = done || line.status == OccurrenceStatus.SKIPPED || line.readOnly
    Column(modifier.padding(vertical = 6.dp)) {
        Format.timeRange(line.start, line.minutes, line.startDayOffset)?.let {
            Text(
                it,
                modifier = Modifier.testTag(RowTags.time(line.item.id)),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Text(
            line.item.title,
            color = if (faded) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (done) TextDecoration.LineThrough else null,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (line.breadcrumb.isNotEmpty()) {
            Text(
                line.breadcrumb.joinToString(" › ") { it.title },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        RowBadges(line, now)
    }
}

@Composable
private fun RowBadges(
    line: DayLine,
    now: Instant,
) {
    val total = line.timer.totalAt(now)
    val labels =
        listOfNotNull(
            if (line.readOnly) "Moved to ${line.occurrence.movedTo?.let { Dates.shortDate(it) } ?: "another day"}" else null,
            if (line.status == OccurrenceStatus.SKIPPED) "Skipped" else null,
            Format.progress(line.progress),
            line.quota?.let { "${it.done}/${it.target} this week" },
            if (line.timer.running) "Running ${Format.clock(total)}" else null,
            Format.logged(total, line.item.targetMinutes)?.takeIf { !(line.timer.running && line.item.targetMinutes == null) },
        )
    if (labels.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEach { label ->
            val strong = label.startsWith("Running") || targetMet(line, total.inWholeMinutes, label)
            Badge(label, if (strong) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

/** A "k/target min" badge counts as met once the logged minutes reach the target (highlighted, A15). */
private fun targetMet(
    line: DayLine,
    minutes: Long,
    label: String,
): Boolean {
    val target = line.item.targetMinutes ?: return false
    return label.endsWith("/$target min") && minutes >= target
}

@Composable
private fun RowActions(
    host: DayHost,
    line: DayLine,
) {
    val date = line.occurrence.date
    val days = host.env.planning.days
    val running = line.timer.runningEntryId
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = {
            host.actions.run {
                if (running != null) days.stopTimer(running) else days.startTimer(line.item.id, date)
            }
        },
        modifier = Modifier.testTag(RowTags.timer(line.item.id)),
    ) {
        Icon(
            if (running != null) PlannerIcons.stop else PlannerIcons.play,
            (if (running != null) "Stop" else "Start") + " timer for ${line.item.title}",
            tint = if (running != null) colors.primary else colors.onSurfaceVariant,
        )
    }
    IconButton(
        onClick = { host.actions.run { tomorrow(host, line) } },
        modifier = Modifier.testTag(RowTags.tomorrow(line.item.id)),
    ) {
        Icon(PlannerIcons.tomorrow, "Move ${line.item.title} to tomorrow")
    }
    RowMenu(host, line)
}

/** The → button: moves the line to the next day (or undoes the move when it came from there). */
private suspend fun tomorrow(
    host: DayHost,
    line: DayLine,
) {
    val from = line.occurrence.date
    val result =
        host.env.planning.days
            .moveToTomorrow(line.item.id, from)
    host.actions.say(Messages.moved(result, from.plus(1, DateTimeUnit.DAY)))
}

@Composable
private fun RowMenu(
    host: DayHost,
    line: DayLine,
) {
    var open by remember { mutableStateOf(false) }
    val date = line.occurrence.date
    val p = host.env.planning
    val skipped = line.status == OccurrenceStatus.SKIPPED

    @Composable
    fun item(
        label: String,
        action: () -> Unit,
    ) {
        DropdownMenuItem(
            text = { Text(label) },
            onClick = {
                open = false
                action()
            },
            modifier = Modifier.testTag(UiTags.option(label)),
        )
    }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(RowTags.more(line.item.id))) {
            Icon(PlannerIcons.more, "More actions for ${line.item.title}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            item("Move to date…") { host.dialog(TodayDialog.MoveTo(line)) }
            item("Edit time…") { host.dialog(TodayDialog.EditTime(line)) }
            item("Copy to…") { host.dialog(TodayDialog.CopyTo(line)) }
            item("Log time…") { host.dialog(TodayDialog.LogTime(line)) }
            item(if (skipped) "Unskip" else "Skip") {
                val status = if (skipped) OccurrenceStatus.OPEN else OccurrenceStatus.SKIPPED
                host.actions.run { p.days.setStatus(line.item.id, date, status) }
            }
            if (line.repeats) {
                item("Delete…") { host.dialog(TodayDialog.DeleteRepeating(line.item.id, line.item.title, date)) }
            } else {
                item("Remove from day") {
                    host.actions.run {
                        if (!p.backlog.removeFromDay(line.item.id, date)) host.actions.say("Nothing to remove")
                    }
                }
            }
        }
    }
}
