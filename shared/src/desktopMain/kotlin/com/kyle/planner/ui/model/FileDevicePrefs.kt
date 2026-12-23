package com.kyle.planner.ui.model

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * [DevicePrefs] in a small text file next to the database, one project id per line. A file that cannot be read or
 * written only loses the choice, never the app's data.
 */
class FileDevicePrefs(
    private val file: Path,
) : DevicePrefs {
    private var hidden: Set<String> = read()

    override var hiddenProjects: Set<String>
        get() = hidden
        set(value) {
            hidden = value
            write(value)
        }

    private fun read(): Set<String> =
        try {
            if (Files.exists(file)) Files.readAllLines(file).filter { it.isNotBlank() }.toSet() else emptySet()
        } catch (ignored: IOException) {
            emptySet()
        }

    private fun write(ids: Set<String>) {
        try {
            file.parent?.let { Files.createDirectories(it) }
            Files.write(file, ids.sorted())
        } catch (ignored: IOException) {
            // The choice still holds until the app closes.
        }
    }

    companion object {
        const val FILE_NAME = "hidden-projects.txt"
    }
}
