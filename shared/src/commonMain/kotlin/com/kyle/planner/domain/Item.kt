package com.kyle.planner.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

data class Item(
    val id: String,
    val kind: ItemKind,
    val title: String,
    val notes: String = "",
    val projectId: String? = null,
    val parentId: String? = null,
    val priority: Int = PRIORITY_NONE,
    val dueDate: LocalDate? = null,
    val defaultStartTime: LocalTime? = null,
    val defaultMinutes: Int? = null,
    val targetMinutes: Int? = null,
    val sortKey: String = "",
    val archived: Boolean = false,
    val deleted: Boolean = false,
    /** The id in the system the item was imported from; unique among items. */
    val externalId: String? = null,
    /** A task's done state as stated by an import (or a later tick); null = derived from its occurrences. */
    val doneOverride: Boolean? = null,
) {
    fun validationError(): String? =
        when {
            priority !in PRIORITY_NONE..PRIORITY_HIGHEST -> "priority must be 0..3, was $priority"
            parentId == id -> "an item cannot be its own parent"
            else -> null
        }

    companion object {
        const val PRIORITY_NONE = 0
        const val PRIORITY_HIGHEST = 3
    }
}
