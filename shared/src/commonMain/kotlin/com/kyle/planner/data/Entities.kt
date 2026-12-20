package com.kyle.planner.data

import com.kyle.planner.sync.FieldKey
import kotlinx.serialization.json.JsonElement

object Entities {
    val all: List<EntitySpec> = listOf(ProjectSpec, ItemSpec, ScheduleSpec, OccurrenceSpec, TimeEntrySpec, SettingsSpec, DaySpec)

    fun byName(entity: String): EntitySpec? = all.firstOrNull { it.entity == entity }

    /** Why [value] cannot be stored under [key], or null if it can (unknown entities and fields are accepted). */
    fun problem(
        key: FieldKey,
        value: JsonElement,
    ): String? {
        val spec = byName(key.entity) ?: return null
        if (!spec.acceptsId(key.entityId)) return "${key.entity} id '${key.entityId}' is not valid"
        val column = spec.column(key.field)
        return if (column != null && column.encode(value).isFailure) "${key.entity}.${key.field} cannot hold $value" else null
    }
}
