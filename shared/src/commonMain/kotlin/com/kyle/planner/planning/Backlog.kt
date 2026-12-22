package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate

/** The master list of unscheduled tasks (Plan tab) and the item detail page. */
object Backlog {
    /** Open, non-recurring, not-yet-done tasks grouped by project (no-project group first), by priority then due date. */
    fun groups(
        data: PlanningData,
        today: LocalDate,
    ): List<BacklogGroup> {
        val open = data.openOccurrences.mapTo(LinkedHashSet()) { it.itemId }
        val candidates =
            data.items.filter {
                it.kind == ItemKind.TASK &&
                    !it.archived &&
                    data.schedulesByItem[it.id].isNullOrEmpty() &&
                    it.id !in data.doneItemIds &&
                    it.id !in open
            }
        val order =
            compareByDescending<Item> { it.priority }
                .thenBy(nullsLast<LocalDate>()) { it.dueDate }
                .thenBy { it.sortKey }
                .thenBy { it.id }
        val byProject = candidates.sortedWith(order).groupBy { projectIdOf(data, it) }
        val projects =
            data.projects
                .filter { byProject.containsKey(it.id) }
                .sortedWith(compareBy({ it.sortKey }, { it.id }))
        return (listOf(null) + projects).mapNotNull { project ->
            byProject[project?.id]?.let { items -> BacklogGroup(project, items.map { entry(data, it, today) }) }
        }
    }

    fun detail(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ): ItemDetail? {
        val item = data.itemsById[itemId] ?: return null
        val children =
            (data.childrenByParent[itemId] ?: emptyList())
                .sortedWith(compareBy({ it.sortKey }, { it.id }))
                .map { ChildLine(it, isDone(data, it, date), DayPlanner.progress(data, it, date)) }
        return ItemDetail(
            item,
            DayPlanner.breadcrumb(data, item),
            DayPlanner.progress(data, item, date),
            children,
            (data.schedulesByItem[itemId] ?: emptyList()).sortedBy { it.startDate },
            isDone(data, item, date),
        )
    }

    private fun entry(
        data: PlanningData,
        item: Item,
        today: LocalDate,
    ): BacklogEntry = BacklogEntry(item, DayPlanner.breadcrumb(data, item), DayPlanner.progress(data, item, today))

    private fun isDone(
        data: PlanningData,
        item: Item,
        date: LocalDate,
    ): Boolean =
        if (item.kind == ItemKind.TASK) {
            item.id in data.doneItemIds
        } else {
            data.storedOn(date)[item.id]?.status == OccurrenceStatus.DONE
        }

    private fun projectIdOf(
        data: PlanningData,
        item: Item,
    ): String? = DayPlanner.breadcrumb(data, item).firstOrNull { it.isProject }?.id
}
