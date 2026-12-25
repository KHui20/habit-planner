package com.kyle.planner.ui.model

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * [DevicePrefs] in small text files next to the database: the hidden projects in [file], one id per line, and the
 * switches that are on in [OPTIONS_FILE_NAME] beside it. A file that cannot be read or written only loses the choice,
 * never the app's data.
 */
class FileDevicePrefs(
    private val file: Path,
) : DevicePrefs {
    private val options = file.resolveSibling(OPTIONS_FILE_NAME)
    private var hidden: Set<String> = read(file)
    private var on: Set<String> = read(options)

    override var hiddenProjects: Set<String>
        get() = hidden
        set(value) {
            hidden = value
            write(file, value)
        }

    override var showDeleted: Boolean
        get() = SHOW_DELETED in on
        set(value) = switch(SHOW_DELETED, value)

    override var showMoved: Boolean
        get() = SHOW_MOVED in on
        set(value) = switch(SHOW_MOVED, value)

    override var exactAlarmsAsked: Boolean
        get() = EXACT_ALARMS_ASKED in on
        set(value) = switch(EXACT_ALARMS_ASKED, value)

    private fun switch(
        name: String,
        value: Boolean,
    ) {
        on = if (value) on + name else on - name
        write(options, on)
    }

    private fun read(file: Path): Set<String> =
        try {
            if (Files.exists(file)) Files.readAllLines(file).filter { it.isNotBlank() }.toSet() else emptySet()
        } catch (ignored: IOException) {
            emptySet()
        }

    private fun write(
        file: Path,
        lines: Set<String>,
    ) {
        try {
            file.parent?.let { Files.createDirectories(it) }
            Files.write(file, lines.sorted())
        } catch (ignored: IOException) {
            // The choice still holds until the app closes.
        }
    }

    companion object {
        const val FILE_NAME = "hidden-projects.txt"
        const val OPTIONS_FILE_NAME = "view-options.txt"
        private const val SHOW_DELETED = "show-deleted"
        private const val SHOW_MOVED = "show-moved"
        private const val EXACT_ALARMS_ASKED = "exact-alarms-asked"
    }
}
