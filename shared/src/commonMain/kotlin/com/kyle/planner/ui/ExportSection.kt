package com.kyle.planner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.planning.isoWeekEnd
import com.kyle.planner.planning.isoWeekStart
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.ExportMessages
import kotlinx.datetime.LocalDate

/** Settings › Export time log: the dates (this week, Monday to Sunday, to begin with), then the file is handed over. */
@Composable
internal fun ExportSettings(
    env: AppEnv,
    row: @Composable (onClick: () -> Unit) -> Unit,
) {
    var from by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf<LocalDate?>(null) }
    var to by rememberSaveable(stateSaver = LocalDateSaver) { mutableStateOf<LocalDate?>(null) }
    val actions = LocalActions.current
    val system = rememberExportTarget()
    val target = LocalExportTargetOverride.current ?: system
    row {
        actions.run {
            val today = env.planner.today()
            from = today.isoWeekStart()
            to = today.isoWeekEnd()
        }
    }
    val start = from ?: return
    val end = to ?: return
    val close = {
        from = null
        to = null
    }
    ExportDialog(start, end, { from = it }, { to = it }, close) {
        close()
        actions.run { export(env, start, end, target)?.let { actions.say(it) } }
    }
}

/** Builds and hands over the file; the answer is what to tell the user, if anything. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // whatever fails is shown, not a crash; nothing is logged
private suspend fun export(
    env: AppEnv,
    from: LocalDate,
    to: LocalDate,
    target: ExportTarget,
): String? {
    val file =
        try {
            env.planning.export.timeLog(from, to)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            return ExportMessages.NOT_READ
        }
    if (file.rows == 0) return ExportMessages.nothingLogged(from, to)
    return ExportMessages.of(target.send(file.name, file.bytes))
}

@Composable
private fun ExportDialog(
    from: LocalDate,
    to: LocalDate,
    onFrom: (LocalDate) -> Unit,
    onTo: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
) {
    var picking by rememberSaveable { mutableStateOf("") }
    val backwards = to < from
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export time log") },
        text = {
            Column {
                SettingRow("From", ExportMessages.date(from), null, UiTags.EXPORT_FROM) { picking = UiTags.EXPORT_FROM }
                SettingRow("To", ExportMessages.date(to), null, UiTags.EXPORT_TO) { picking = UiTags.EXPORT_TO }
                if (backwards) {
                    Text(
                        ExportMessages.BACKWARDS,
                        Modifier.padding(horizontal = 16.dp).testTag(UiTags.EXPORT_PROBLEM),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onExport, enabled = !backwards, modifier = Modifier.testTag(UiTags.EXPORT_CONFIRM)) {
                Text("Export")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    when (picking) {
        UiTags.EXPORT_FROM -> DatePickDialog(from, onFrom) { picking = "" }
        UiTags.EXPORT_TO -> DatePickDialog(to, onTo) { picking = "" }
    }
}
