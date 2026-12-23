@file:OptIn(ExperimentalLayoutApi::class)

package com.kyle.planner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.Project
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Commands
import com.kyle.planner.ui.model.Messages
import com.kyle.planner.ui.model.PlanRow

/** The colours a project can have, as ARGB (the value stored in `project.color`; 0 = none). */
internal val PROJECT_COLORS =
    listOf(
        "None" to 0L,
        "Red" to 0xFFC62828,
        "Orange" to 0xFFEF6C00,
        "Yellow" to 0xFFF9A825,
        "Green" to 0xFF2E7D32,
        "Teal" to 0xFF00838F,
        "Blue" to 0xFF1565C0,
        "Purple" to 0xFF6A1B9A,
        "Pink" to 0xFFAD1457,
    )

private const val OPAQUE = 0xFF000000
private const val LARGE_FONT = 1.3f

private fun swatch(value: Long): Color = Color(value or OPAQUE)

/** A section header of the Plan list: the plain "Inbox" one, or a project's with its handle, arrow, colour and menu. */
@Composable
internal fun ProjectHeader(
    host: PlanHost,
    row: PlanRow.Header,
    handle: Modifier,
) {
    val project = row.project
    if (project == null) {
        SectionHeader("Inbox", inset = true) { AddTaskButton(host, null) }
    } else {
        ProjectTitle(host, project, row.hidden, handle)
    }
    if (row.empty && !row.hidden) {
        Text(
            if (project == null) "No unscheduled tasks. New tasks without a day land here." else "No unscheduled tasks",
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun ProjectTitle(
    host: PlanHost,
    project: Project,
    hidden: Boolean,
    handle: Modifier,
) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(handle.testTag(UiTags.projectHandle(project.id)).size(28.dp, 48.dp), contentAlignment = Alignment.Center) {
            Icon(PlannerIcons.dragHandle, "Reorder ${project.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(
            onClick = { host.act(PlanAction.Fold(project.id)) },
            modifier = Modifier.testTag(UiTags.projectArrow(project.id)),
        ) {
            Icon(
                if (hidden) PlannerIcons.chevronLeft else PlannerIcons.expandMore,
                (if (hidden) "Show tasks of " else "Hide tasks of ") + project.name,
            )
        }
        if (project.color != 0L) {
            Box(Modifier.padding(end = 8.dp).size(12.dp).background(swatch(project.color), CircleShape))
        }
        Text(
            project.name,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        AddTaskButton(host, project.id)
        ProjectMenu(host, project)
    }
}

@Composable
private fun AddTaskButton(
    host: PlanHost,
    projectId: String?,
) {
    val add = { host.act(PlanAction.NewTask(projectId)) }
    val tag = Modifier.testTag(UiTags.option("add_task_" + (projectId ?: "inbox")))
    // With large fonts the words would squeeze the project's name into a few letters a line.
    if (projectId != null && LocalDensity.current.fontScale > LARGE_FONT) {
        IconButton(onClick = add, modifier = tag) { Icon(PlannerIcons.add, "New task in this project") }
    } else {
        TextButton(onClick = add, modifier = tag) { Text("+ Task") }
    }
}

@Composable
private fun ProjectMenu(
    host: PlanHost,
    project: Project,
) {
    var open by remember { mutableStateOf(false) }

    @Composable
    fun entry(
        label: String,
        action: PlanAction,
    ) {
        DropdownMenuItem(
            text = { Text(label) },
            onClick = {
                open = false
                host.act(action)
            },
            modifier = Modifier.testTag(UiTags.option(label)),
        )
    }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(UiTags.projectMenu(project.id))) {
            Icon(PlannerIcons.more, "More actions for project ${project.name}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entry("Edit project…", PlanAction.EditProject(project))
            entry("Delete project…", PlanAction.DeleteProject(project))
        }
    }
}

/** Name, colour and notes of a project. */
@Composable
internal fun EditProjectDialog(
    env: AppEnv,
    project: Project,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    var name by remember { mutableStateOf(project.name) }
    var color by remember { mutableStateOf(project.color) }
    var notes by remember { mutableStateOf(project.notes.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit project") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth().testTag(UiTags.PROMPT_FIELD),
                    label = { Text("Name") },
                    singleLine = true,
                )
                if (name.isBlank()) ErrorText("Required")
                Text("Colour", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                ColorChoices(color) { color = it }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    modifier = Modifier.fillMaxWidth().testTag(UiTags.PROJECT_NOTES),
                    label = { Text("Notes") },
                    minLines = 3,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    actions.run { Commands.editProject(env, project.id, name, color, notes) }
                    onDismiss()
                },
                modifier = Modifier.testTag(UiTags.SAVE),
                enabled = name.isNotBlank(),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ColorChoices(
    chosen: Long,
    onChoose: (Long) -> Unit,
) {
    FlowRow {
        PROJECT_COLORS.forEach { (label, value) ->
            val ring = if (value == chosen) MaterialTheme.colorScheme.onSurface else Color.Transparent
            Box(
                Modifier
                    .size(48.dp)
                    .testTag(UiTags.projectColor(label))
                    .selectable(value == chosen, role = Role.RadioButton) { onChoose(value) }
                    .semantics { contentDescription = "Colour: $label" },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(40.dp).border(2.dp, ring, CircleShape), contentAlignment = Alignment.Center) {
                    val dot = Modifier.size(28.dp)
                    if (value == 0L) {
                        // "None" is an empty circle
                        Box(dot.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                    } else {
                        Box(dot.background(swatch(value), CircleShape))
                    }
                }
            }
        }
    }
}

/** Asks before a project goes to the trash, saying how much goes with it. */
@Composable
internal fun DeleteProjectDialog(
    env: AppEnv,
    dialog: PlanDialog.DeleteProject,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    ConfirmDialog("Delete project “${dialog.project.name}”?", Messages.deleteProject(dialog.contents), "Delete", {
        actions.run { env.planner.projects.delete(dialog.project.id) }
    }, onDismiss)
}
