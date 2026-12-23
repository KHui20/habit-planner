@file:OptIn(ExperimentalLayoutApi::class)

package com.kyle.planner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.QuickAddDraft

/** The "+" sheet: title, task or habit, repeat, time block, timer target, project and priority. */
@Composable
fun QuickAddDialog(
    heading: String,
    initial: QuickAddDraft,
    projects: List<Project>,
    onSave: (QuickAddDraft) -> Unit,
    onDismiss: () -> Unit,
    onFromPlan: ((QuickAddDraft) -> Unit)? = null,
) {
    val draft = rememberSaveable(stateSaver = DraftSaver(initial)) { mutableStateOf(initial) }
    val problem = draft.value.problem()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(heading) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onFromPlan != null) {
                    TextButton(onClick = { onFromPlan(draft.value) }, modifier = Modifier.testTag(CalendarTags.FROM_PLAN)) {
                        Text("From Plan list")
                    }
                }
                QuickAddFields(draft.value, projects) { draft.value = it }
                if (draft.value.title.isNotBlank() && problem != null) ErrorText(problem)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(draft.value)
                    onDismiss()
                },
                modifier = Modifier.testTag(UiTags.SAVE),
                enabled = problem == null,
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun QuickAddFields(
    draft: QuickAddDraft,
    projects: List<Project>,
    onChange: (QuickAddDraft) -> Unit,
) {
    OutlinedTextField(
        value = draft.title,
        onValueChange = { onChange(draft.copy(title = it)) },
        modifier = Modifier.fillMaxWidth().testTag(UiTags.TITLE_FIELD),
        label = { Text("Title") },
        singleLine = true,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ItemKind.entries.forEach { kind ->
            FilterChip(
                selected = draft.kind == kind,
                onClick = { onChange(draft.copy(kind = kind)) },
                label = { Text(if (kind == ItemKind.HABIT) "Habit" else "Task") },
                modifier = Modifier.testTag(UiTags.option(kind.name)),
            )
        }
    }
    Label("Repeat")
    RepeatEditor(draft.repeat) { onChange(draft.copy(repeat = it)) }
    Label("Time (optional)")
    NumberField(draft.start, { onChange(draft.copy(start = it)) }, "Start (HH:mm)", UiTags.START_FIELD)
    NumberField(draft.minutes, { onChange(draft.copy(minutes = it)) }, "Duration (minutes)", UiTags.MINUTES_FIELD)
    NumberField(draft.target, { onChange(draft.copy(target = it)) }, "Timer target (minutes, optional)", UiTags.TARGET_FIELD)
    ProjectAndPriority(draft, projects, onChange)
}

@Composable
private fun ProjectAndPriority(
    draft: QuickAddDraft,
    projects: List<Project>,
    onChange: (QuickAddDraft) -> Unit,
) {
    if (projects.isNotEmpty()) {
        Label("Project")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = draft.projectId == null,
                onClick = { onChange(draft.copy(projectId = null)) },
                label = { Text("None") },
            )
            projects.forEach { p ->
                FilterChip(
                    selected = draft.projectId == p.id,
                    onClick = { onChange(draft.copy(projectId = p.id)) },
                    label = { Text(p.name) },
                )
            }
        }
    }
    Label("Priority")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PRIORITIES.forEach { p ->
            FilterChip(
                selected = draft.priority == p,
                onClick = { onChange(draft.copy(priority = p)) },
                label = { Text(Format.priority(p) ?: "None") },
            )
        }
    }
}

private val PRIORITIES = listOf(0, 1, 2, 3)

@Composable
private fun Label(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
}
