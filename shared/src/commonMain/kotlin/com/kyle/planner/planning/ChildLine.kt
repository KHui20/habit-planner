package com.kyle.planner.planning

import com.kyle.planner.domain.Item

data class ChildLine(
    val item: Item,
    val done: Boolean,
    val progress: Progress?,
)
