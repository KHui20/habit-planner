@file:OptIn(ExperimentalMaterial3Api::class)

package com.kyle.planner.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kyle.planner.AppInfo
import com.kyle.planner.data.TRASH_DAYS
import com.kyle.planner.domain.Settings
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Format
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

private const val DAY_START_PICKER = "day_start"
private const val ZONE_PICKER = "zone"
private const val HALF_HOURS = 48
private const val HALF_HOUR = 30
private const val DIALOG_LIST_HEIGHT = 360

/** The Settings tab: day start, cascade default, time zone, reminders, data, hidden rows and the About rows. */
@Composable
fun SettingsScreen(env: AppEnv) {
    val settings by rememberFlow<Settings?>(null, env) { env.planner.settings.observe() }
    var picker by rememberSaveable { mutableStateOf("") }
    val actions = LocalActions.current
    val update: ((Settings) -> Settings) -> Unit = { change -> actions.run { env.planner.settings.update(change) } }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings") }, actions = { UndoRedoButtons() }, windowInsets = WindowInsets(0, 0, 0, 0))
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        val s = settings ?: return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            DaySettings(s, { picker = DAY_START_PICKER }, update)
            ZoneSettings(env, s, { picker = ZONE_PICKER }, update)
            ReminderSettings()
            DataSettings(env)
            HiddenRows()
            About(env)
        }
        when (picker) {
            DAY_START_PICKER ->
                DayStartDialog(s.dayStart, { t -> update { it.copy(dayStart = t) } }) { picker = "" }
            ZONE_PICKER ->
                ZoneDialog({ z -> update { it.copy(timeZoneId = z) } }) { picker = "" }
        }
    }
}

@Composable
private fun DaySettings(
    s: Settings,
    onPickStart: () -> Unit,
    update: ((Settings) -> Settings) -> Unit,
) {
    SectionHeader("Day")
    val note = "Before this time it still counts as the day before"
    SettingRow("Day starts at", Format.time(s.dayStart), note, DAY_START_PICKER, onPickStart)
    SwitchRow("Cascade times on new days", "Each day's own switch is on Today", s.cascadeDefault, UiTags.CASCADE_DEFAULT) { on ->
        update { it.copy(cascadeDefault = on) }
    }
}

@Composable
private fun ZoneSettings(
    env: AppEnv,
    s: Settings,
    onPickZone: () -> Unit,
    update: ((Settings) -> Settings) -> Unit,
) {
    SectionHeader("Time zone")
    val device = env.deviceZone.current().id
    SwitchRow("Use device time zone", device, s.timeZoneId == null, UiTags.ZONE_DEVICE) { on ->
        update { it.copy(timeZoneId = if (on) null else device) }
    }
    s.timeZoneId?.let { SettingRow("Time zone", it, "All dates and times follow this zone", ZONE_PICKER, onPickZone) }
}

@Composable
private fun DataSettings(env: AppEnv) {
    SectionHeader("Data")
    ImportSettings(env) { pick ->
        SettingRow("Import projects", "Choose file", "Add or update projects and tasks from a JSON file", UiTags.IMPORT, pick)
    }
    ExportSettings(env) { open ->
        SettingRow("Export time log", "CSV", "Your logged time as a spreadsheet file, for the dates you choose", UiTags.EXPORT, open)
    }
}

/** What Today, Plan and Calendar leave out unless asked (D25); saved on this device only. */
@Composable
private fun HiddenRows() {
    val options = LocalViewOptions.current
    SectionHeader("Hidden rows")
    val deleted = "Greyed, with Restore. Erased $TRASH_DAYS days after deletion; logged time stays"
    SwitchRow("Show deleted", deleted, options.showDeleted, UiTags.SHOW_DELETED) { options.showDeleted = it }
    SwitchRow("Show moved", "“Moved to …” lines, with Undo move", options.showMoved, UiTags.SHOW_MOVED) {
        options.showMoved = it
    }
}

@Composable
private fun About(env: AppEnv) {
    val warning by rememberFlow(false, env) { env.planner.clockWarning }
    SectionHeader("About")
    SettingRow("Version", "${AppInfo.NAME} ${AppInfo.VERSION}", null, UiTags.VERSION) {}
    if (warning) {
        Text(
            "This device's clock looks wrong. Set the date and time to automatic so edits sync correctly.",
            Modifier.padding(16.dp),
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
internal fun SettingRow(
    title: String,
    value: String,
    note: String?,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (note != null) {
                Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SwitchRow(
    title: String,
    note: String,
    on: Boolean,
    tag: String,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

/** Half-hour choices from 00:00 to 23:30. */
@Composable
private fun DayStartDialog(
    current: LocalTime,
    onPick: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = remember { List(HALF_HOURS) { LocalTime(it / 2, (it % 2) * HALF_HOUR) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Day starts at") },
        text = {
            LazyColumn(Modifier.heightIn(max = DIALOG_LIST_HEIGHT.dp)) {
                items(options) { t ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .testTag(UiTags.option(Format.time(t)))
                            .selectable(selected = t == current, role = Role.RadioButton) {
                                onPick(t)
                                onDismiss()
                            }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = t == current, onClick = null)
                        Text(Format.time(t), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A searchable list of region zones ("Area/City"; the "Etc/" ones are left out). */
@Composable
private fun ZoneDialog(
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val zones = remember { TimeZone.availableZoneIds.filter { '/' in it && !it.startsWith("Etc/") }.sorted() }
    val needle = query.trim().replace(' ', '_')
    val shown = zones.filter { it.contains(needle, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Time zone") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().testTag(UiTags.PROMPT_FIELD),
                    label = { Text("Search (e.g. Vancouver)") },
                    singleLine = true,
                )
                LazyColumn(Modifier.heightIn(max = DIALOG_LIST_HEIGHT.dp)) {
                    items(shown) { zone ->
                        Text(
                            zone,
                            Modifier
                                .fillMaxWidth()
                                .testTag(UiTags.option(zone))
                                .clickable {
                                    onPick(zone)
                                    onDismiss()
                                }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
