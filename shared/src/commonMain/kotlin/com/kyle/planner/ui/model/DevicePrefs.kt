package com.kyle.planner.ui.model

/**
 * Choices that belong to this device only: they are kept outside the database, so they are never in the change log and
 * never sync. Each platform stores them in its own way.
 */
interface DevicePrefs {
    /** Ids of the projects whose task list is hidden on the Plan tab. */
    var hiddenProjects: Set<String>
}

/** Forgets everything when the app closes (tests and previews). */
class InMemoryDevicePrefs : DevicePrefs {
    override var hiddenProjects: Set<String> = emptySet()
}
