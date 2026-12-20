package com.kyle.planner.data.repo

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.kyle.planner.data.Writer
import com.kyle.planner.data.toDomainOrNull
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.db.Time_entry
import com.kyle.planner.domain.TimeEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

class TimeEntryRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    fun observeAll(): Flow<List<TimeEntry>> = mapped(db.timeEntryQueries.selectLive())

    fun observeForOccurrence(occurrenceId: String): Flow<List<TimeEntry>> = mapped(db.timeEntryQueries.selectForOccurrence(occurrenceId))

    fun observeRunning(): Flow<List<TimeEntry>> = mapped(db.timeEntryQueries.selectRunning(::Time_entry))

    suspend fun get(id: String): TimeEntry? =
        withContext(context) {
            db.timeEntryQueries
                .selectLiveById(id)
                .executeAsOneOrNull()
                ?.toDomainOrNull()
        }

    suspend fun create(entry: TimeEntry) {
        writer.write { it.timeEntries.create(entry) }
    }

    suspend fun start(
        id: String,
        occurrenceId: String,
        at: Instant,
    ): TimeEntry = writer.write { it.timeEntries.start(id, occurrenceId, at) }

    suspend fun stop(
        id: String,
        at: Instant,
    ): TimeEntry? = writer.write { it.timeEntries.stop(id, at) }

    suspend fun update(
        id: String,
        transform: (TimeEntry) -> TimeEntry,
    ): TimeEntry? = writer.write { it.timeEntries.update(id, transform) }

    suspend fun delete(id: String) {
        writer.write { it.timeEntries.delete(id) }
    }

    private fun mapped(query: Query<Time_entry>): Flow<List<TimeEntry>> =
        query.asFlow().mapToList(context).map { rows -> rows.mapNotNull { it.toDomainOrNull() } }
}
