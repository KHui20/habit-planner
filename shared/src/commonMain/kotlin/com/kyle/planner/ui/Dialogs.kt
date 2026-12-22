@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.kyle.planner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.Input
import com.kyle.planner.ui.model.RepeatDraft
import com.kyle.planner.ui.model.RepeatKind
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** A date picker in a dialog (the date is taken as a UTC calendar day, as the picker reports it). */
@Composable
fun DatePickDialog(
    initial: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let {
                    onPick(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date)
                    onDismiss()
                }
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DatePicker(state)
    }
}

/** Start time and duration of a line; an empty start leaves the line untimed, an empty duration clears the length. */
@Composable
fun TimeFrameDialog(
    title: String,
    start: LocalTime?,
    minutes: Int?,
    onSave: (LocalTime?, Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var startText by remember { mutableStateOf(start?.let { Format.time(it) } ?: "") }
    var minutesText by remember { mutableStateOf(minutes?.toString() ?: "") }
    val problem =
        when {
            startText.isNotBlank() && Input.parseTime(startText) == null -> "Start time looks wrong; use 07:30"
            minutesText.isNotBlank() && Input.parseMinutes(minutesText) == null -> "Duration must be 1 to 1440 minutes"
            else -> null
        }
    val save = { s: LocalTime? ->
        onSave(s, Input.parseMinutes(minutesText))
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(startText, { startText = it }, "Start (HH:mm)", UiTags.START_FIELD)
                NumberField(minutesText, { minutesText = it }, "Duration (minutes)", UiTags.MINUTES_FIELD)
                if (problem != null) ErrorText(problem)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { save(Input.parseTime(startText)) },
                modifier = Modifier.testTag(UiTags.SAVE),
                enabled = problem == null,
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row {
                if (start != null) TextButton(onClick = { save(null) }) { Text("Clear time") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** One text (or number) field in a dialog; Save stays disabled while [PromptSpec.validate] reports a problem. */
@Composable
fun TextPromptDialog(
    spec: PromptSpec,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(spec.initial) }
    val problem = spec.validate(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.testTag(UiTags.PROMPT_FIELD),
                    label = { Text(spec.label) },
                    singleLine = true,
                    keyboardOptions = if (spec.number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                )
                if (text.isNotEmpty() && problem != null) ErrorText(problem)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(text)
                    onDismiss()
                },
                modifier = Modifier.testTag(UiTags.SAVE),
                enabled = problem == null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The repeat kind chips plus what the chosen kind needs (weekday chips, or a number field). */
@Composable
fun RepeatEditor(
    draft: RepeatDraft,
    onChange: (RepeatDraft) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RepeatKind.entries.forEach { kind ->
                FilterChip(
                    selected = draft.kind == kind,
                    onClick = { onChange(draft.copy(kind = kind)) },
                    label = { Text(kind.label) },
                    modifier = Modifier.testTag(UiTags.option(kind.name)),
                )
            }
        }
        when (draft.kind) {
            RepeatKind.WEEKDAYS -> WeekdayChips(draft, onChange)
            RepeatKind.EVERY_N_DAYS, RepeatKind.TIMES_PER_WEEK -> {
                val label = if (draft.kind == RepeatKind.EVERY_N_DAYS) "Every how many days" else "Times per week"
                NumberField(draft.n, { onChange(draft.copy(n = it)) }, label, UiTags.option("repeat_n"))
            }
            RepeatKind.NONE, RepeatKind.DAILY -> Unit
        }
    }
}

@Composable
private fun WeekdayChips(
    draft: RepeatDraft,
    onChange: (RepeatDraft) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.entries.forEach { day ->
            val on = day in draft.weekdays
            FilterChip(
                selected = on,
                onClick = { onChange(draft.copy(weekdays = if (on) draft.weekdays - day else draft.weekdays + day)) },
                label = { Text(Dates.dayLetter(day)) },
                modifier = Modifier.testTag(UiTags.option(day.name)),
            )
        }
    }
}

/** Changes the repeat rule of one item; the new rule applies from today on. */
@Composable
fun RepeatDialog(
    initial: RepeatDraft,
    onSave: (RepeatDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf(initial) }
    val problem = draft.problem()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repeat") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RepeatEditor(draft) { draft = it }
                Text(
                    "Changes apply from today; past days keep their history.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (problem != null) ErrorText(problem)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(draft)
                    onDismiss()
                },
                modifier = Modifier.testTag(UiTags.SAVE),
                enabled = problem == null,
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().testTag(tag),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}
