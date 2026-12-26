package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter

private const val SUFFIX = "csv"

@Composable
actual fun rememberExportTarget(): ExportTarget =
    ExportTarget { name, bytes ->
        val chosen = chooseFile(name)
        if (chosen == null) ExportResult.Cancelled else withContext(Dispatchers.IO) { save(chosen, bytes) }
    }

/** [file], with ".csv" added unless its name already ends in it. */
internal fun withCsvSuffix(file: File): File = if (file.name.endsWith(".$SUFFIX", ignoreCase = true)) file else File(file.path + ".$SUFFIX")

/** Where to write after [selected] was picked: null to stay in the dialog, because a file there must not be replaced. */
internal fun saveTarget(
    selected: File,
    replace: (File) -> Boolean,
): File? = withCsvSuffix(selected).takeIf { !it.exists() || replace(it) }

/** Writes beside [target] and then takes its place, so that a failure leaves an existing file as it was. */
@Suppress("SwallowedException") // the user is told; nothing is logged
internal fun save(
    target: File,
    bytes: ByteArray,
): ExportResult =
    try {
        val part = Files.createTempFile(target.absoluteFile.parentFile.toPath(), "planner-export", ".part")
        try {
            Files.write(part, bytes)
            Files.move(part, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(part)
        }
        ExportResult.Saved(target.absolutePath)
    } catch (e: IOException) {
        ExportResult.Failed
    }

/** The system save dialog, on the UI thread in an event of its own. */
private suspend fun chooseFile(name: String): File? =
    suspendCancellableCoroutine { waiting ->
        // a failure reaches the caller instead of leaving it waiting
        SwingUtilities.invokeLater { waiting.resumeWith(runCatching { showSaveDialog(name) }) }
    }

private fun showSaveDialog(name: String): File? {
    // without this the dialog has Java's own look; the app has no other Swing windows
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    var target: File? = null
    val chooser =
        object : JFileChooser() {
            override fun approveSelection() {
                target = saveTarget(selectedFile) { confirmReplace(this, it) } ?: return
                super.approveSelection()
            }
        }
    chooser.dialogTitle = "Export time log"
    chooser.fileFilter = FileNameExtensionFilter("CSV files", SUFFIX)
    chooser.selectedFile = File(chooser.currentDirectory, name)
    return if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) target else null
}

private fun confirmReplace(
    dialog: JFileChooser,
    file: File,
): Boolean =
    JOptionPane.showConfirmDialog(
        dialog,
        "${file.name} already exists. Replace it?",
        "Export time log",
        JOptionPane.YES_NO_OPTION,
        JOptionPane.WARNING_MESSAGE,
    ) == JOptionPane.YES_OPTION
