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
    /** [item] as it is on the day looked at: what a repeating item's page shows and edits. */
    val shown: Item = item,
    /** The item has a line on that day that "This one" could change. */
    val onDay: Boolean = false,
)
