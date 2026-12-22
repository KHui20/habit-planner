package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Schedule

data class ItemDetail(
    val item: Item,
    val breadcrumb: List<Crumb>,
    val progress: Progress?,
    val children: List<ChildLine>,
    val schedules: List<Schedule>,
    val done: Boolean,
)
