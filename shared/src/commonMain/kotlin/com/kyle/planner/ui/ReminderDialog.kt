package com.kyle.planner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kyle.planner.ui.model.Input
import com.kyle.planner.ui.model.ReminderMessages

private val PRESETS = listOf(null, 0, 5, 10, 15, 30, 60)

/** An item's reminder: off, at the start time, or some minutes before it. A choice saves at once. */
@Composable
internal fun ReminderDialog(
    current: Int?,
    onSave: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var other by remember { mutableStateOf(current?.takeIf { it !in PRESETS }?.toString() ?: "") }
    val save = { minutes: Int? ->
        onSave(minutes)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reminder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Rings on each day this has a start time.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                PRESETS.forEach { minutes -> Choice(minutes, minutes == current) { save(minutes) } }
                NumberField(other, { other = it }, "Other: minutes before", UiTags.REMINDER_MINUTES)
                if (other.isNotBlank() && Input.parseMinutes(other) == null) ErrorText("Enter 1 to 1440 minutes")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { save(Input.parseMinutes(other)) },
                modifier = Modifier.testTag(UiTags.SAVE),
                enabled = Input.parseMinutes(other) != null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(
    minutes: Int?,
    selected: Boolean,
    onPick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(UiTags.option("reminder_${minutes ?: "off"}"))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onPick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(ReminderMessages.setting(minutes), Modifier.padding(start = 12.dp))
    }
}
