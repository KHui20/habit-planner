package com.kyle.planner.data

import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.sync.DELETED_FIELD

object OccurrenceSpec : EntitySpec("occurrence", "occurrence") {
    val status = text("status", accepts = enumName<OccurrenceStatus>())
    val movedTo = text("movedTo", true, isoDate)
    val plannedStart = text("plannedStart", true, isoTime)
    val plannedMinutes = integer("plannedMinutes", true)
    val startDayOffset = integer("startDayOffset")
    val sortKey = text("sortKey")
    val completedAt = integer("completedAt", true)
    val pushed = json("pushed") { PushedJson.decodeOrNull(it) != null }
    val deleted = boolean(DELETED_FIELD)
    val title = text("title", true)
    val notes = text("notes", true)
    val reminderMinutesBefore = integer("reminderMinutesBefore", true)
    val targetMinutes = integer("targetMinutes", true)

    override fun acceptsId(entityId: String): Boolean = OccurrenceId.parseOrNull(entityId) != null

    override fun identityColumns(entityId: String): List<Pair<String, String>> {
        val (itemId, date) = OccurrenceId.parse(entityId)
        return listOf("item_id" to itemId, "date" to date.toString())
    }
}
