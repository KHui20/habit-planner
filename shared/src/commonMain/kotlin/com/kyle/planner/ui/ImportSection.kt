package com.kyle.planner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kyle.planner.importing.ImportError
import com.kyle.planner.importing.ImportFile
import com.kyle.planner.importing.ImportParseResult
import com.kyle.planner.importing.ImportParser
import com.kyle.planner.importing.ImportSummary
import com.kyle.planner.ui.model.AppEnv
import com.kyle.planner.ui.model.Messages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the import shows after a file was picked. */
private sealed interface ImportState {
    data class Failed(
        val problems: ImportParseResult.Invalid,
    ) : ImportState

    data class Preview(
        val file: ImportFile,
        val summary: ImportSummary,
    ) : ImportState
}

/** Settings › Import projects: pick a file, see what it would do (or what is wrong with it), then confirm. */
@Composable
internal fun ImportSettings(
    env: AppEnv,
    row: @Composable (onClick: () -> Unit) -> Unit,
) {
    var state by remember { mutableStateOf<ImportState?>(null) }
    val actions = LocalActions.current
    val onPicked: (PickedFile) -> Unit = { picked -> actions.run { state = examine(env, picked) } }
    val override = LocalImportPickerOverride.current
    val system = rememberImportPicker(onPicked)
    row { if (override != null) override(onPicked) else system() }
    val close = { state = null }
    when (val shown = state) {
        null -> Unit
        is ImportState.Failed -> ErrorsDialog(shown.problems, close)
        is ImportState.Preview ->
            PreviewDialog(shown.summary, close) {
                close()
                actions.run { actions.say(Messages.imported(env.planning.importer.apply(shown.file))) }
            }
    }
}

/** Reads and checks the picked file and works out the preview; nothing is written. */
@Suppress("TooGenericExceptionCaught") // whatever the platform throws for an unreadable file is shown, not a crash
private suspend fun examine(
    env: AppEnv,
    picked: PickedFile,
): ImportState {
    val result =
        withContext(Dispatchers.Default) {
            try {
                ImportParser.parse(picked.read(ImportParser.MAX_BYTES + 1))
            } catch (e: Exception) {
                ImportParseResult.Invalid(listOf(ImportError("$", "The file could not be read (${e.message})")))
            }
        }
    return when (result) {
        is ImportParseResult.Invalid -> ImportState.Failed(result)
        is ImportParseResult.Valid -> ImportState.Preview(result.file, env.planning.importer.preview(result.file))
    }
}

@Composable
private fun ErrorsDialog(
    problems: ImportParseResult.Invalid,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nothing was imported") },
        text = { Lines(Messages.importErrors(problems), UiTags.IMPORT_ERRORS) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun PreviewDialog(
    summary: ImportSummary,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (summary.changesNothing) "Nothing to import" else "Import projects?") },
        text = { Lines(Messages.importPreview(summary), UiTags.IMPORT_PREVIEW) },
        confirmButton = {
            if (summary.changesNothing) {
                TextButton(onClick = onDismiss) { Text("Close") }
            } else {
                TextButton(onClick = onConfirm, modifier = Modifier.testTag(UiTags.IMPORT_CONFIRM)) { Text("Import") }
            }
        },
        dismissButton = {
            if (!summary.changesNothing) TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun Lines(
    lines: List<String>,
    tag: String,
) {
    Column(Modifier.testTag(tag).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.forEach { Text(it) }
    }
}
