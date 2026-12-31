package com.kyle.planner.data

import com.kyle.planner.db.ItemQueries
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.OccurrenceId
import kotlinx.serialization.json.JsonElement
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
    private val marks = scope

    /** Logs [value] under [field], which is no column (see [FOLLOWING_PREFIX]). */
    internal fun mark(
        id: String,
        field: String,
        value: JsonElement,
    ) = marks.mark(ItemSpec, id, field, value)

    override fun create(entity: Item) {
        requireNoCycle(entity.id, entity.parentId)
        requireFreeExternalId(entity.id, entity.externalId)
        super.create(entity)
    }

    override fun update(
        id: String,
        transform: (Item) -> Item,
    ): Item? =
        super.update(id) { current ->
            transform(current).also {
                if (it.parentId != current.parentId) requireNoCycle(id, it.parentId)
                if (it.externalId != current.externalId) requireFreeExternalId(id, it.externalId)
            }
        }

    /**
     * Moves the item and its live descendants to the trash, stopping their running timers at the delete instant. The
     * item goes first and each row before the ones under it: Restore reads "deleted together" from that order (see
     * `TrashIndex`). An item already in the trash keeps the clock of its delete.
     */
    override fun delete(id: String) {
        val at = now()
        val root = listOf(id).filter { queries.selectById(it).executeAsOneOrNull()?.deleted != true }
        (root + liveDescendantIds(queries, id)).forEach { target ->
            timeEntries.stopRunning(at) { OccurrenceId.parseOrNull(it.occurrenceId)?.first == target }
            super.delete(target)
        }
    }

    /** `externalId` is unique among items, trashed ones included. Not a database constraint: a merge must not fail. */
    private fun requireFreeExternalId(
        id: String,
        externalId: String?,
    ) {
        if (externalId == null) return
        val taken = queries.selectByExternalId(externalId).executeAsList().any { it != id }
        require(!taken) { "another item already has the external id $externalId" }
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
