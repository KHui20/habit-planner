package com.kyle.planner.planning

import com.kyle.planner.domain.Project

/** One project's tasks in the master list; [project] is null for tasks without a project. */
data class BacklogGroup(
    val project: Project?,
    val entries: List<BacklogEntry>,
)
