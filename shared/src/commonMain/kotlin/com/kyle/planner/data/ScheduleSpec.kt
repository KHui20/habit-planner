package com.kyle.planner.data

import com.kyle.planner.sync.DELETED_FIELD

object ScheduleSpec : EntitySpec("schedule", "schedule") {
    val itemId = text("itemId", nullable = true)
    val rule = json("rule") { RecurrenceJson.decodeOrNull(it) != null }
    val startDate = text("startDate", true, isoDate)
    val endDate = text("endDate", true, isoDate)
    val deleted = boolean(DELETED_FIELD)
    val title = text("title", true)
    val notes = text("notes", true)
    val defaultStartTime = text("defaultStartTime", true) { it.isEmpty() || isoTime(it) }
    val defaultMinutes = integer("defaultMinutes", true)
    val reminderMinutesBefore = integer("reminderMinutesBefore", true)
    val targetMinutes = integer("targetMinutes", true)
}
