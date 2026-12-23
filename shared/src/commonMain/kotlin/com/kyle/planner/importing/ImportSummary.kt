package com.kyle.planner.importing

/** What an import does, as counted for the preview; "tasks" include subtasks. */
data class ImportSummary(
    val projectsAdded: Int = 0,
    val projectsUpdated: Int = 0,
    val tasksAdded: Int = 0,
    val tasksUpdated: Int = 0,
    /** Projects and tasks that already match the file. */
    val unchanged: Int = 0,
    /** Existing tasks that the file marks done, and that it reopens (restored ones included). */
    val markedDone: Int = 0,
    val reopened: Int = 0,
    /** Rows taken out of the trash (D48), the parents they need included; not counted as updated. */
    val projectsRestored: Int = 0,
    val tasksRestored: Int = 0,
    /** Day lines that will be ticked and unticked (D47). */
    val dayTicks: Int = 0,
    val dayUnticks: Int = 0,
    /** Projects whose notes the database cannot hold. */
    val projectNotesIgnored: Int = 0,
) {
    val changesNothing: Boolean
        get() = projectsAdded + projectsUpdated + projectsRestored + tasksAdded + tasksUpdated + tasksRestored == 0
}
