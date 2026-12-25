package com.kyle.planner.data

import com.kyle.planner.db.ItemQueries
import com.kyle.planner.db.ProjectQueries
import com.kyle.planner.domain.Project

class ProjectWrites(
    scope: Writer.WriteScope,
    private val queries: ProjectQueries,
    private val itemQueries: ItemQueries,
    private val items: ItemWrites,
) : EntityWrites<Project>(
        scope,
        ProjectSpec,
        Project::id,
        Project::toFields,
        { null },
        { queries.selectById(it).executeAsOneOrNull()?.toDomain() },
    ) {
    override fun create(entity: Project) {
        requireFreeExternalId(entity.id, entity.externalId)
        super.create(entity)
    }

    override fun update(
        id: String,
        transform: (Project) -> Project,
    ): Project? =
        super.update(id) { current ->
            transform(current).also { if (it.externalId != current.externalId) requireFreeExternalId(id, it.externalId) }
        }

    /** `externalId` is unique among projects, trashed ones included. Not a database constraint: a merge must not fail. */
    private fun requireFreeExternalId(
        id: String,
        externalId: String?,
    ) {
        if (externalId == null) return
        val taken = queries.selectByExternalId(externalId).executeAsList().any { it != id }
        require(!taken) { "another project already has the external id $externalId" }
    }

    /**
     * Moves the project and everything in it to the trash (D29): tombstones only, items through the item delete
     * (which stops their running timers). Time entries and occurrences are kept.
     *
     * The order is part of the data: the project is tombstoned first, so every item deleted with it has a later
     * `deleted` clock than the project, and every item that was already in the trash an earlier one (Restore brings
     * back exactly the former, see `Trash`). Items go from the top of each tree down, for the same reason: a row is
     * always tombstoned before its subtasks. Deleting a project that is already deleted does nothing.
     */
    override fun delete(id: String) {
        if (queries.selectById(id).executeAsOneOrNull()?.deleted != false) return
        val inProject = liveProjectItemIds(itemQueries, id)
        super.delete(id)
        // parents before their subtasks
        inProject.sortedBy(::depth).forEach { itemId ->
            // Already gone if an ancestor earlier in the list took it along.
            if (itemQueries.selectById(itemId).executeAsOneOrNull()?.deleted == false) items.delete(itemId)
        }
    }

    private fun depth(itemId: String): Int {
        val seen = mutableSetOf<String>()
        var cursor: String? = itemId
        while (cursor != null && seen.add(cursor)) cursor = itemQueries.selectById(cursor).executeAsOneOrNull()?.parent_id
        return seen.size
    }
}
