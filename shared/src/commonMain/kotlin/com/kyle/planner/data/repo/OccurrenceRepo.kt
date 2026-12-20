package com.kyle.planner.data.repo

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.kyle.planner.data.Writer
import com.kyle.planner.data.toDomain
import com.kyle.planner.db.PlannerDatabase
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.coroutines.CoroutineContext
import com.kyle.planner.db.Occurrence as OccurrenceRow

class OccurrenceRepo(
    private val db: PlannerDatabase,
    private val writer: Writer,
    private val context: CoroutineContext,
) {
    fun observeBetween(
        from: LocalDate,
        to: LocalDate,
    ): Flow<List<Occurrence>> = mapped(db.occurrenceQueries.selectBetween(from.toString(), to.toString()))

    fun observeForItem(itemId: String): Flow<List<Occurrence>> = mapped(db.occurrenceQueries.selectForItem(itemId))

    suspend fun get(
        itemId: String,
        date: LocalDate,
    ): Occurrence? =
        withContext(context) {
            db.occurrenceQueries
                .selectById(OccurrenceId.of(itemId, date))
                .executeAsOneOrNull()
                ?.toDomain()
                ?.takeUnless { it.deleted }
        }

    suspend fun create(occurrence: Occurrence) {
        writer.write { it.occurrences.create(occurrence) }
    }

    suspend fun update(
        itemId: String,
        date: LocalDate,
        transform: (Occurrence) -> Occurrence,
    ): Occurrence = writer.write { it.occurrences.update(itemId, date, transform) }

    suspend fun delete(
        itemId: String,
        date: LocalDate,
    ) {
        writer.write { it.occurrences.delete(itemId, date) }
    }

    private fun mapped(query: Query<OccurrenceRow>): Flow<List<Occurrence>> =
        query.asFlow().mapToList(context).map { rows -> rows.map { it.toDomain() } }
}
