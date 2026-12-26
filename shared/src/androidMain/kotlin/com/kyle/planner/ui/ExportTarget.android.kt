package com.kyle.planner.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Both as in the app's manifest and `res/xml/export_paths.xml`. */
private const val EXPORT_DIRECTORY = "exports"
private const val AUTHORITY_SUFFIX = ".exports"
private const val CSV = "text/csv"

@Composable
actual fun rememberExportTarget(): ExportTarget {
    val context = LocalContext.current
    return remember(context) { ExportTarget { name, bytes -> share(context, name, bytes) } }
}

/** The file goes into the app's cache and only the app picked in the share sheet may read it; no storage permission. */
@Suppress("SwallowedException") // the user is told; nothing is logged
private suspend fun share(
    context: Context,
    name: String,
    bytes: ByteArray,
): ExportResult {
    val file =
        try {
            withContext(Dispatchers.IO) { replaceExport(File(context.cacheDir, EXPORT_DIRECTORY), name, bytes) }
        } catch (e: IOException) {
            return ExportResult.Failed
        }
    val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType(CSV)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(name, uri) // the read grant follows the clip through the share sheet
    // the manifest's <queries> entry makes the apps that take a CSV file visible here
    if (context.packageManager.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY).isEmpty()) {
        return ExportResult.NoShareTarget
    }
    return try {
        context.startActivity(Intent.createChooser(send, null))
        ExportResult.Shared
    } catch (e: ActivityNotFoundException) {
        ExportResult.NoShareTarget
    }
}
