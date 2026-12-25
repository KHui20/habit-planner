package com.kyle.planner.ui.model

import android.content.Context

private const val FILE = "device_prefs"
private const val HIDDEN_PROJECTS = "hidden_projects"
private const val SHOW_DELETED = "show_deleted"
private const val SHOW_MOVED = "show_moved"
private const val EXACT_ALARMS_ASKED = "exact_alarms_asked"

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

    override var showDeleted: Boolean = prefs.getBoolean(SHOW_DELETED, false)
        set(value) {
            field = value
            prefs.edit().putBoolean(SHOW_DELETED, value).apply()
        }

    override var showMoved: Boolean = prefs.getBoolean(SHOW_MOVED, false)
        set(value) {
            field = value
            prefs.edit().putBoolean(SHOW_MOVED, value).apply()
        }

    override var exactAlarmsAsked: Boolean = prefs.getBoolean(EXACT_ALARMS_ASKED, false)
        set(value) {
            field = value
            prefs.edit().putBoolean(EXACT_ALARMS_ASKED, value).apply()
        }
}
