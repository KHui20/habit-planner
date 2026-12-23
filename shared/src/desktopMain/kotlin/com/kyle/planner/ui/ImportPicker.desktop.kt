package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
actual fun rememberImportPicker(onPicked: (PickedFile) -> Unit): () -> Unit =
    {
        val dialog = FileDialog(null as Frame?, "Import projects", FileDialog.LOAD)
        dialog.isVisible = true // modal: returns when the dialog is closed
        val name = dialog.file
        if (name != null) {
            val file = File(dialog.directory, name)
            onPicked(PickedFile { limit -> file.inputStream().use { it.readUpTo(limit) } })
        }
        dialog.dispose()
    }
