package com.kyle.planner.ui

import java.io.File
import java.io.IOException

/**
 * Writes [bytes] as [name] into [directory], which holds nothing but the latest export: older ones are removed first.
 * Throws [IOException] when the file cannot be written.
 */
internal fun replaceExport(
    directory: File,
    name: String,
    bytes: ByteArray,
): File {
    directory.mkdirs()
    directory.listFiles()?.forEach { it.delete() }
    val file = File(directory, name)
    file.writeBytes(bytes)
    return file
}
