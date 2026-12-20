package com.kyle.planner.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

const val DELETED_FIELD = "deleted"

/** Total order of changes to one field: HLC, then change id, then value text (deterministic tie-break). */
val ChangeOrder: Comparator<Change> = compareBy({ it.hlc }, { it.id }, { it.value.toString() })

/** True when this change wins over [current] (or there is none). */
fun Change.beats(current: Change?): Boolean = current == null || ChangeOrder.compare(this, current) > 0

fun Map<FieldKey, Change>.applyChange(change: Change): Map<FieldKey, Change> =
    if (change.beats(this[change.key])) this + (change.key to change) else this

fun merge(
    a: Map<FieldKey, Change>,
    b: Map<FieldKey, Change>,
): Map<FieldKey, Change> = b.values.fold(a) { acc, change -> acc.applyChange(change) }

fun foldChanges(changes: Iterable<Change>): Map<FieldKey, Change> = changes.fold(emptyMap()) { acc, change -> acc.applyChange(change) }

/** Merged state per entity, without tombstoned entities. */
fun Map<FieldKey, Change>.project(): Map<EntityKey, Map<String, JsonElement>> =
    values
        .groupBy({ EntityKey(it.key.entity, it.key.entityId) }, { it.key.field to it.value })
        .mapValues { (_, fields) -> fields.toMap() }
        .filterValues { it[DELETED_FIELD] != JsonPrimitive(true) }
