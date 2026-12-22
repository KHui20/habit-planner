package com.kyle.planner.planning

import com.kyle.planner.domain.Project

data class ProjectTree(
    val project: Project?,
    val roots: List<BacklogNode>,
)
