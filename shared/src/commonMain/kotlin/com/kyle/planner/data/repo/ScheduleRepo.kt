package com.kyle.planner.data.repo

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.kyle.planner.data.Writer
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Schedule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import com.kyle.planner.db.Schedule as ScheduleRow

class ScheduleRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    fun observeAll(): Flow<List<Schedule>> = mapped(db.scheduleQueries.selectLive())

    fun observeForItem(itemId: String): Flow<List<Schedule>> = mapped(db.scheduleQueries.selectForItem(itemId))

    suspend fun get(id: String): Schedule? =
        withContext(context) {
            db.scheduleQueries
                .selectById(id)
                .executeAsOneOrNull()
                ?.toDomainOrNull()
                ?.takeUnless { it.deleted }
        }

    suspend fun create(schedule: Schedule) {
        writer.write { it.schedules.create(schedule) }
    }

    suspend fun update(
        id: String,
        transform: (Schedule) -> Schedule,
    ): Schedule? = writer.write { it.schedules.update(id, transform) }

    suspend fun delete(id: String) {
        writer.write { it.schedules.delete(id) }
    }

    private fun mapped(query: Query<ScheduleRow>): Flow<List<Schedule>> =
        query.asFlow().mapToList(context).map { rows -> rows.mapNotNull { it.toDomainOrNull() } }
}
