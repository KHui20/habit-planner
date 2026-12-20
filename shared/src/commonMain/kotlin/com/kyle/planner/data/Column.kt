package com.kyle.planner.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** One synced field of an entity: its JSON value in the change log and its SQL value in the table. */
class Column(
    val field: String,
    val name: String,
    val type: ColumnType,
    val nullable: Boolean,
    private val accepts: (String) -> Boolean,
) {
    /** The SQL value (String, Long or null) for a JSON value, or a failure if this column cannot hold it. */
    fun encode(value: JsonElement): Result<Any?> {
        val sql: Any? = if (value is JsonNull) SqlNull.takeIf { nullable } else sqlValue(value)
        return if (sql == null) {
            Result.failure(IllegalArgumentException("field '$field' ($type) cannot hold $value"))
        } else {
            Result.success(sql.takeUnless { it === SqlNull })
        }
    }

    private fun sqlValue(value: JsonElement): Any? {
        val primitive = value as? JsonPrimitive
        return when (type) {
            ColumnType.JSON -> value.toString().takeIf(accepts)
            ColumnType.TEXT -> primitive?.takeIf { it.isString }?.content?.takeIf(accepts)
            ColumnType.INTEGER -> primitive?.takeUnless { it.isString }?.longOrNull
            ColumnType.BOOLEAN -> primitive?.takeUnless { it.isString }?.booleanOrNull?.let { if (it) 1L else 0L }
        }
    }

    private object SqlNull
}
