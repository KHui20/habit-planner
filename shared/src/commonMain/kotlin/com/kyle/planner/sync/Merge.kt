package com.kyle.planner.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

const val DELETED_FIELD = "deleted"

/** Winning change per field. */
typealias Store = Map<FieldKey, Change>

/** Merged field values per entity. */
typealias Snapshot = Map<EntityKey, Map<String, JsonElement>>

/** Total order of changes to one field: HLC, then change id, then value text (deterministic tie-break). */
val ChangeOrder: Comparator<Change> = compareBy({ it.hlc }, { it.id }, { it.value.toString() })

/** True when this change wins over [current] (or there is none). */
fun Change.beats(current: Change?): Boolean = current == null || ChangeOrder.compare(this, current) > 0

fun Store.applyChange(change: Change): Store = if (change.beats(this[change.key])) this + (change.key to change) else this

fun merge(
    a: Store,
    b: Store,
): Store = b.values.fold(a) { acc, change -> acc.applyChange(change) }

fun foldChanges(changes: Iterable<Change>): Store = changes.fold(emptyMap()) { acc, change -> acc.applyChange(change) }

/** Merged state per entity, without tombstoned entities. */
fun Store.project(): Snapshot =
    values
        .groupBy({ EntityKey(it.key.entity, it.key.entityId) }, { it.key.field to it.value })
        .mapValues { (_, fields) -> fields.toMap() }
        .filterValues { it[DELETED_FIELD] != JsonPrimitive(true) }
