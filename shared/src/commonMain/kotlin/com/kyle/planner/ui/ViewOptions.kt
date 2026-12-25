package com.kyle.planner.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kyle.planner.ui.model.DevicePrefs

/** The "Show deleted" and "Show moved" switches (D25) as the screens see them: saved on this device only. */
class ViewOptions(
    private val prefs: DevicePrefs,
) {
    private var deleted by mutableStateOf(prefs.showDeleted)
    private var moved by mutableStateOf(prefs.showMoved)

    var showDeleted: Boolean
        get() = deleted
        set(value) {
            deleted = value
            prefs.showDeleted = value
        }

    var showMoved: Boolean
        get() = moved
        set(value) {
            moved = value
            prefs.showMoved = value
        }
}

val LocalViewOptions = compositionLocalOf<ViewOptions> { error("ViewOptions not provided") }
