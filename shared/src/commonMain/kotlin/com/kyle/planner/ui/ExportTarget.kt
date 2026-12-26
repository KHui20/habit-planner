package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** What became of an export file. */
sealed interface ExportResult {
    /** Written where the user chose (desktop). */
    data class Saved(
        val path: String,
    ) : ExportResult

    /** Handed to the share sheet (Android), which takes it from there. */
    data object Shared : ExportResult

    data object Cancelled : ExportResult

    data object NoShareTarget : ExportResult

    data object Failed : ExportResult
}

/** Hands an export file to the user: Android's share sheet, the desktop's save dialog. */
fun interface ExportTarget {
    suspend fun send(
        fileName: String,
        bytes: ByteArray,
    ): ExportResult
}

@Composable
expect fun rememberExportTarget(): ExportTarget

/** Replaces the system dialog where there is none to click (UI tests). */
val LocalExportTargetOverride = staticCompositionLocalOf<ExportTarget?> { null }
