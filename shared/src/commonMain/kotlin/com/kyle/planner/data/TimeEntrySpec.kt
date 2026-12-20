package com.kyle.planner.data

import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.sync.DELETED_FIELD

object TimeEntrySpec : EntitySpec("timeEntry", "time_entry") {
    val occurrenceId = text("occurrenceId", true) { OccurrenceId.parseOrNull(it) != null }
    val startedAt = integer("startedAt", true)
    val endedAt = integer("endedAt", true)
    val manual = boolean("manual")
    val deleted = boolean(DELETED_FIELD)
}
