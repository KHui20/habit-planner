package com.kyle.planner.ui.model

/**
 * Choices that belong to this device only: they are kept outside the database, so they are never in the change log and
 * never sync. Each platform stores them in its own way.
 */
interface DevicePrefs {
    /** Ids of the projects whose task list is hidden on the Plan tab. */
    var hiddenProjects: Set<String>

    /** "Show deleted": rows in the trash are listed, greyed, with Restore. Off by default (D25). */
    var showDeleted: Boolean

    /** "Show moved": the "Moved to …" lines are listed, with Undo move. Off by default (D25). */
    var showMoved: Boolean

    /** The one-time prompt for "Alarms & reminders" has been answered, or was not needed (D58). */
    var exactAlarmsAsked: Boolean
}

/** Forgets everything when the app closes (tests and previews). */
class InMemoryDevicePrefs : DevicePrefs {
    override var hiddenProjects: Set<String> = emptySet()
    override var showDeleted: Boolean = false
    override var showMoved: Boolean = false
    override var exactAlarmsAsked: Boolean = false
}
