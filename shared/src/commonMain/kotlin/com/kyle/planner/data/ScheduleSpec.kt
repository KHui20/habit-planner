package com.kyle.planner.data

import com.kyle.planner.sync.DELETED_FIELD

object ScheduleSpec : EntitySpec("schedule", "schedule") {
    val itemId = text("itemId", nullable = true)
    val rule = json("rule") { RecurrenceJson.decodeOrNull(it) != null }
    val startDate = text("startDate", true, isoDate)
    val endDate = text("endDate", true, isoDate)
    val deleted = boolean(DELETED_FIELD)
}
