package com.kyle.planner.ui.model

import android.content.Context

private const val FILE = "device_prefs"
private const val HIDDEN_PROJECTS = "hidden_projects"

/**
 * [DevicePrefs] in the app's SharedPreferences. The constructor reads the file, so build it off the main thread; later
 * reads come from memory and writes are saved in the background.
 */
class SharedDevicePrefs(
    context: Context,
) : DevicePrefs {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private var hidden: Set<String> = prefs.getStringSet(HIDDEN_PROJECTS, null)?.toSet().orEmpty()

    override var hiddenProjects: Set<String>
        get() = hidden
        set(value) {
            hidden = value
            prefs.edit().putStringSet(HIDDEN_PROJECTS, value).apply()
        }
}
