package com.kyle.planner.data

import com.kyle.planner.db.OccurrenceQueries
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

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
    /** A line made where one was before (deleted, or undone) does not keep that one's one-day values. */
    override fun create(entity: Occurrence) {
        super.create(entity)
        val stored = scope.stored(OccurrenceSpec, entity.id)
        val own = entity.toFields()
        val stale =
            listOf(OccurrenceSpec.title, OccurrenceSpec.notes, OccurrenceSpec.reminderMinutesBefore, OccurrenceSpec.targetMinutes)
                .filter { it !in own && stored[it.field].let { value -> value != null && value != JsonNull } }
        if (stale.isNotEmpty()) scope.put(OccurrenceSpec, entity.id, stale.associateWith { JsonNull })
    }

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
