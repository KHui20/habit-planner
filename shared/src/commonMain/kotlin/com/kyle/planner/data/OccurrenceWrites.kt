package com.kyle.planner.data

import com.kyle.planner.db.OccurrenceQueries
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonElement

/** Occurrences always exist (a missing row reads as the default "virtual" occurrence). */
class OccurrenceWrites(
    private val scope: Writer.WriteScope,
    queries: OccurrenceQueries,
) : EntityWrites<Occurrence>(
        scope,
        OccurrenceSpec,
        Occurrence::id,
        Occurrence::toFields,
        { null },
        { id -> queries.selectById(id).executeAsOneOrNull()?.toDomain() ?: virtualOccurrence(id) },
    ) {
    fun update(
        itemId: String,
        date: LocalDate,
        transform: (Occurrence) -> Occurrence,
    ): Occurrence = requireNotNull(update(OccurrenceId.of(itemId, date), transform))

    fun delete(
        itemId: String,
        date: LocalDate,
    ) {
        delete(OccurrenceId.of(itemId, date))
    }

    /** Logs [value] under [field], which is no column (see [REMOVED_FIELD]). */
    internal fun mark(
        id: String,
        field: String,
        value: JsonElement,
    ) = scope.mark(OccurrenceSpec, id, field, value)

    internal fun marked(
        id: String,
        field: String,
    ): JsonElement? = scope.stored(OccurrenceSpec, id)[field]
}
