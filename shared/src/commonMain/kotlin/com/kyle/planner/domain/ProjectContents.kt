package com.kyle.planner.domain

/** What goes to the trash with a project: [tasks] (subtasks, scheduled and done ones included) and [habits]. */
data class ProjectContents(
    val tasks: Int,
    val habits: Int,
)
