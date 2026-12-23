package com.kyle.planner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.planning.BacklogGroup
import com.kyle.planner.ui.model.Messages
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** "From Plan list": puts an unscheduled task or subtask of the Plan list in the slot. */
@Composable
internal fun PlanPickDialog(
    host: DayHost,
    date: LocalDate,
    start: LocalTime?,
    minutes: Int?,
    onDismiss: () -> Unit,
) {
    val groups by rememberFlow<List<BacklogGroup>?>(null, host.env) {
        host.env.planning.backlog
            .observeBacklog()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("From Plan list") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (groups?.isEmpty() == true) Text("Nothing unscheduled in your Plan.")
                groups.orEmpty().forEach { group ->
                    Text(
                        group.project?.name ?: "Inbox",
                        Modifier.padding(top = 8.dp),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    group.entries.forEach { entry ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    host.actions.run {
                                        val added =
                                            host.env.planning.backlog
                                                .addToDay(entry.item.id, date, start, minutes)
                                        host.actions.say(Messages.added(added != null, date))
                                    }
                                    onDismiss()
                                }.testTag(CalendarTags.planPick(entry.item.id))
                                .heightIn(min = 48.dp)
                                .padding(vertical = 6.dp),
                        ) {
                            Text(entry.item.title, style = MaterialTheme.typography.bodyLarge)
                            val path = entry.breadcrumb.filter { !it.isProject }
                            if (path.isNotEmpty()) {
                                Text(
                                    path.joinToString(" › ") { it.title },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
