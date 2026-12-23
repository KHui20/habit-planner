package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The platform's "open a file" dialog (Android: Storage Access Framework; desktop: the system file dialog).
 * Call the returned function to show it; [onPicked] runs only if a file was chosen.
 */
@Composable
expect fun rememberImportPicker(onPicked: (PickedFile) -> Unit): () -> Unit

/** Replaces the system dialog where there is none to click (UI tests). */
val LocalImportPickerOverride = staticCompositionLocalOf<(((PickedFile) -> Unit) -> Unit)?> { null }
