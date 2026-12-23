package com.kyle.planner.data

import com.kyle.planner.sync.DELETED_FIELD

object ProjectSpec : EntitySpec("project", "project") {
    val name = text("name")
    val color = integer("color")
    val archived = boolean("archived")
    val sortKey = text("sortKey")
    val deleted = boolean(DELETED_FIELD)
    val externalId = text("externalId", nullable = true)
    val notes = text("notes", nullable = true)
}
