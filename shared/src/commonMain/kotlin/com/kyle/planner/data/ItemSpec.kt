package com.kyle.planner.data

import com.kyle.planner.domain.ItemKind
import com.kyle.planner.sync.DELETED_FIELD

object ItemSpec : EntitySpec("item", "item") {
    val kind = text("kind", accepts = enumName<ItemKind>())
    val title = text("title")
    val notes = text("notes")
    val projectId = text("projectId", nullable = true)
    val parentId = text("parentId", nullable = true)
    val priority = integer("priority")
    val dueDate = text("dueDate", true, isoDate)
    val defaultStartTime = text("defaultStartTime", true, isoTime)
    val defaultMinutes = integer("defaultMinutes", true)
    val targetMinutes = integer("targetMinutes", true)
    val sortKey = text("sortKey")
    val archived = boolean("archived")
    val deleted = boolean(DELETED_FIELD)
    val externalId = text("externalId", nullable = true)
    val doneOverride = boolean("doneOverride", nullable = true)
    val reminderMinutesBefore = integer("reminderMinutesBefore", true)
}
