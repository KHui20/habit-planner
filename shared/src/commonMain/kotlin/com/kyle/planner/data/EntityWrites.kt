package com.kyle.planner.data

import com.kyle.planner.sync.DELETED_FIELD
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

open class EntityWrites<T : Any>(
    private val scope: Writer.WriteScope,
    private val spec: EntitySpec,
    private val idOf: (T) -> String,
    private val fieldsOf: (T) -> Map<Column, JsonElement>,
    private val invalid: (T) -> String?,
    private val load: (String) -> T?,
) {
    open fun create(entity: T) {
        invalid(entity)?.let { throw IllegalArgumentException(it) }
        scope.put(spec, idOf(entity), fieldsOf(entity))
    }

    /**
     * Loads, transforms and writes back the changed fields; null if [id] does not exist.
     * A value that was already invalid may stay invalid; a valid one may not become invalid.
     */
    open fun update(
        id: String,
        transform: (T) -> T,
    ): T? {
        val current = load(id) ?: return null
        val next = transform(current)
        require(idOf(next) == id) { "update must not change the id ($id -> ${idOf(next)})" }
        if (invalid(current) == null) invalid(next)?.let { throw IllegalArgumentException(it) }
        scope.putChanged(spec, id, fieldsOf(current), fieldsOf(next))
        return next
    }

    /** Tombstone: sets `deleted = true`. */
    open fun delete(id: String) {
        val column = requireNotNull(spec.column(DELETED_FIELD))
        scope.put(spec, id, mapOf(column to JsonPrimitive(true)))
    }
}
