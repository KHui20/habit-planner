package com.kyle.planner.planning

import com.kyle.planner.domain.Item

data class BacklogNode(
    val item: Item,
    val done: Boolean,
    val progress: Progress?,
    val children: List<BacklogNode>,
)
