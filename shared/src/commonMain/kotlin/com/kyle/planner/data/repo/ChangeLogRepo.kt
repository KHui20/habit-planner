package com.kyle.planner.data.repo

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.kyle.planner.db.Change_log
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.sync.Change
import com.kyle.planner.sync.FieldKey
import com.kyle.planner.sync.Hlc
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext

class ChangeLogRepo(
    private val db: PlannerDatabase,
    private val context: CoroutineContext,
) {
    suspend fun all(): List<Change> =
        withContext(context) {
            db.changeLogQueries
                .selectAll()
                .executeAsList()
                .map { it.toChange() }
        }

    /** This device's changes after [after] (all of them when null), in clock order. */
    suspend fun byDeviceAfter(
        deviceId: String,
        after: Hlc?,
    ): List<Change> =
        withContext(context) {
            db.changeLogQueries
                .selectByDeviceAfter(deviceId, after?.encode() ?: "")
                .executeAsList()
                .map { it.toChange() }
        }

    fun observeQuarantined(): Flow<List<Change>> =
        db.changeLogQueries
            .selectQuarantined()
            .asFlow()
            .mapToList(context)
            .map { rows -> rows.map { it.toChange() } }
}

fun Change_log.toChange(): Change =
    Change(id, device_id, Hlc.decode(hlc), FieldKey(entity, entity_id, field_), Json.parseToJsonElement(value_json))
