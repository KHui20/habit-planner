package com.kyle.planner.planning

import com.kyle.planner.domain.Item

data class BacklogEntry(
    val item: Item,
    val breadcrumb: List<Crumb>,
    val progress: Progress?,
)
