package com.kyle.planner.importing

/** What an import does, as counted for the preview; "tasks" include subtasks. */
data class ImportSummary(
    val projectsAdded: Int = 0,
    val projectsUpdated: Int = 0,
    val tasksAdded: Int = 0,
    val tasksUpdated: Int = 0,
    /** Projects and tasks that already match the file. */
    val unchanged: Int = 0,
    /** Existing tasks among [tasksUpdated] that the file marks done, and that it reopens. */
    val markedDone: Int = 0,
    val reopened: Int = 0,
    /** Rows of the file that are in the trash here: they stay there and are not updated. */
    val trashedProjects: Int = 0,
    val trashedTasks: Int = 0,
    /** New tasks not added because their project or parent task is in the trash. */
    val skippedUnderTrash: Int = 0,
    /** Projects whose notes the database cannot hold. */
    val projectNotesIgnored: Int = 0,
) {
    val changesNothing: Boolean get() = projectsAdded + projectsUpdated + tasksAdded + tasksUpdated == 0
}
