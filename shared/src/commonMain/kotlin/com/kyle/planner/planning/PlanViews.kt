package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate

/** Read models for the Plan tab (project tree) and the item history / per-day completion views. */
object PlanViews {
    /** The "no project" group first, then every live project in order, each with its root tasks and nested subtasks. */
    fun tree(
        data: PlanningData,
        today: LocalDate,
    ): List<ProjectTree> {
        val groups = Backlog.groups(data, today)
        val inBacklog = groups.flatMap { g -> g.entries.map { it.item.id } }.toSet()
        val rootsByProject =
            groups.associate { group ->
                group.project?.id to
                    group.entries
                        .filter { it.item.parentId !in inBacklog }
                        .map { node(data, it.item, today, LinkedHashSet()) }
            }
        val projects = data.projects.filter { !it.archived }.sortedWith(compareBy({ it.sortKey }, { it.id }))
        return listOf(ProjectTree(null, rootsByProject[null] ?: emptyList())) +
            projects.map { ProjectTree(it, rootsByProject[it.id] ?: emptyList()) }
    }

    /** One [HistoryDay] per date from [to] back to [from] (newest first) for [itemId]. */
    fun history(
        data: PlanningData,
        itemId: String,
        from: LocalDate,
        to: LocalDate,
        today: LocalDate,
    ): List<HistoryDay> =
        from.datesTo(to).reversed().map { date ->
            HistoryDay(date, Entries.of(data, itemId, date)?.let { stateOf(it, today) } ?: DayState.NONE)
        }

    fun completionByDay(
        data: PlanningData,
        from: LocalDate,
        to: LocalDate,
        today: LocalDate,
    ): Map<LocalDate, Completion> = from.datesTo(to).associateWith { Stats.completion(data, it, it, today) }

    private fun stateOf(
        entry: PlanEntry,
        today: LocalDate,
    ): DayState =
        when (entry.occurrence.status) {
            OccurrenceStatus.DONE -> DayState.DONE
            OccurrenceStatus.SKIPPED -> DayState.SKIPPED
            OccurrenceStatus.MOVED -> DayState.MOVED
            OccurrenceStatus.OPEN -> if (entry.date < today && entry.quotaTarget == null) DayState.MISSED else DayState.OPEN
        }

    private fun node(
        data: PlanningData,
        item: Item,
        today: LocalDate,
        seen: MutableSet<String>,
    ): BacklogNode {
        seen.add(item.id)
        val children =
            (data.childrenByParent[item.id] ?: emptyList())
                .filter { !it.archived && it.id !in seen }
                .sortedWith(compareBy({ it.sortKey }, { it.id }))
                .map { node(data, it, today, seen) }
        val done =
            if (item.kind == ItemKind.TASK) {
                item.id in data.doneItemIds
            } else {
                data.storedOn(today)[item.id]?.status == OccurrenceStatus.DONE
            }
        return BacklogNode(item, done, DayPlanner.progress(data, item, today), children)
    }
}
