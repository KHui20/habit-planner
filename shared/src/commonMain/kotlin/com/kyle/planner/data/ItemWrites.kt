package com.kyle.planner.data

import com.kyle.planner.db.ItemQueries
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceId
import kotlin.time.Instant

class ItemWrites(
    scope: Writer.WriteScope,
    private val queries: ItemQueries,
    private val timeEntries: TimeEntryWrites,
    private val now: () -> Instant,
) : EntityWrites<Item>(
        scope,
        ItemSpec,
        Item::id,
        Item::toFields,
        Item::validationError,
        { queries.selectById(it).executeAsOneOrNull()?.toDomain() },
    ) {
    override fun create(entity: Item) {
        requireNoCycle(entity.id, entity.parentId)
        super.create(entity)
    }

    override fun update(
        id: String,
        transform: (Item) -> Item,
    ): Item? =
        super.update(id) { current ->
            transform(current).also { if (it.parentId != current.parentId) requireNoCycle(id, it.parentId) }
        }

    /** Deletes the item and its live descendants, stopping their running timers at the delete instant. */
    override fun delete(id: String) {
        val at = now()
        (listOf(id) + liveDescendantIds(queries, id)).forEach { target ->
            timeEntries.stopRunning(at) { OccurrenceId.parseOrNull(it.occurrenceId)?.first == target }
            super.delete(target)
        }
    }

    private fun requireNoCycle(
        id: String,
        parentId: String?,
    ) {
        val seen = mutableSetOf<String>()
        var cursor = parentId
        while (cursor != null && seen.add(cursor)) {
            require(cursor != id) { "parent $parentId would make item $id its own ancestor" }
            cursor = queries.selectById(cursor).executeAsOneOrNull()?.parent_id
        }
    }
}
