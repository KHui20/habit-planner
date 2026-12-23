package com.kyle.planner.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun rememberImportPicker(onPicked: (PickedFile) -> Unit): () -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                onPicked(
                    PickedFile { limit ->
                        val stream = checkNotNull(resolver.openInputStream(uri)) { "The file could not be opened" }
                        stream.use { it.readUpTo(limit) }
                    },
                )
            }
        }
    // any type: a .json file from a download or a chat is often not labelled as JSON; the content is validated
    return { launcher.launch(arrayOf("*/*")) }
}
