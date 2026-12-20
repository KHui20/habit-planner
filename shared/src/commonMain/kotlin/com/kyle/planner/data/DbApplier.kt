package com.kyle.planner.data

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.kyle.planner.db.Field_clock
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import com.kyle.planner.sync.beats
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Applies changes to the database: change log, per-field winner (`field_clock`) and the entity tables. */
class DbApplier(
    private val db: PlannerDatabase,
    private val driver: SqlDriver,
) {
    fun state(change: Change): LogState =
        when (
            db.changeLogQueries
                .selectApplied(
                    change.id,
                    change.hlc.encode(),
                    change.key.entity,
                    change.key.entityId,
                    change.key.field,
                    change.value.toString(),
                ).executeAsOneOrNull()
        ) {
            null -> LogState.ABSENT
            true -> LogState.APPLIED
            false -> LogState.QUARANTINED
        }

    fun log(
        change: Change,
        applied: Boolean,
    ): QueryResult<Long> =
        db.changeLogQueries.insert(
            change.id,
            change.deviceId,
            change.hlc.encode(),
            change.key.entity,
            change.key.entityId,
            change.key.field,
            change.value.toString(),
            applied,
        )

    fun markApplied(change: Change): QueryResult<Long> =
        db.changeLogQueries.markApplied(
            change.id,
            change.hlc.encode(),
            change.key.entity,
            change.key.entityId,
            change.key.field,
            change.value.toString(),
        )

    /** Records [change] as the field's winner and writes the column if it beats the current winner. */
    fun merge(
        change: Change,
        touched: MutableSet<String>,
    ): ApplyOutcome {
        if (!change.beats(winner(change.key))) return ApplyOutcome.LOST
        recordWinner(change)
        writeColumn(change)?.let { touched += it }
        return ApplyOutcome.WON
    }

    fun winner(key: FieldKey): Change? =
        db.fieldClockQueries
            .select(key.entity, key.entityId, key.field)
            .executeAsOneOrNull()
            ?.toChange()

    fun storedValues(
        entity: String,
        entityId: String,
    ): Map<String, JsonElement> =
        db.fieldClockQueries
            .selectForEntity(entity, entityId)
            .executeAsList()
            .associate { it.field_ to Json.parseToJsonElement(it.value_json) }

    private fun recordWinner(change: Change): QueryResult<Long> =
        db.fieldClockQueries.upsert(
            change.key.entity,
            change.key.entityId,
            change.key.field,
            change.hlc.encode(),
            change.id,
            change.value.toString(),
        )

    /** Writes the winning value into its table; returns the table name, or null for unknown entities/fields. */
    private fun writeColumn(change: Change): String? {
        val spec = Entities.byName(change.key.entity) ?: return null
        val column = spec.column(change.key.field) ?: return null
        val value = column.encode(change.value).getOrThrow()
        ensureRow(spec, change.key.entityId)
        driver.execute(null, "UPDATE ${spec.table} SET ${column.name} = ? WHERE id = ?", 2) {
            bindAny(0, value)
            bindString(1, change.key.entityId)
        }
        return spec.table
    }

    private fun ensureRow(
        spec: EntitySpec,
        entityId: String,
    ) {
        val identity = spec.identityColumns(entityId)
        val names = listOf("id") + identity.map { it.first }
        val values = listOf(entityId) + identity.map { it.second }
        val sql = "INSERT OR IGNORE INTO ${spec.table}(${names.joinToString()}) VALUES (${names.joinToString { "?" }})"
        driver.execute(null, sql, values.size) {
            values.forEachIndexed { i, v -> bindString(i, v) }
        }
    }
}

fun Field_clock.toChange(): Change {
    val hlc = Hlc.decode(hlc)
    return Change(change_id, hlc.deviceId, hlc, FieldKey(entity, entity_id, field_), Json.parseToJsonElement(value_json))
}

fun SqlPreparedStatement.bindAny(
    index: Int,
    value: Any?,
) {
    when (value) {
        null -> bindString(index, null)
        is Long -> bindLong(index, value)
        is String -> bindString(index, value)
        else -> error("unsupported SQL value ${value::class}")
    }
}
