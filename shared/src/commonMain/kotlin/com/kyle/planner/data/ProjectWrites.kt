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
    /**
     * Moves the project and everything in it to the trash (D29): tombstones only, items through the item delete
     * (which stops their running timers). Time entries and occurrences are kept.
     *
     * The order is part of the data: the project is tombstoned first, so every item deleted with it has a later
     * `deleted` clock than the project, and every item that was already in the trash an earlier one (T-022 restores
     * exactly the former). Deleting a project that is already deleted does nothing, to keep that order.
     */
    override fun delete(id: String) {
        if (queries.selectById(id).executeAsOneOrNull()?.deleted != false) return
        val inProject = liveProjectItemIds(itemQueries, id)
        super.delete(id)
        inProject.forEach { itemId ->
            // Already gone if an ancestor earlier in the list took it along.
            if (itemQueries.selectById(itemId).executeAsOneOrNull()?.deleted == false) items.delete(itemId)
        }
    }
}
