package com.kyle.planner.planning

import com.kyle.planner.domain.DaySetting
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.TimeEntry
import kotlinx.datetime.LocalDate

/** A read-only snapshot of everything the planning functions need; all lookups are built once here. */
data class PlanningData(
    val items: List<Item>,
    val projects: List<Project>,
    val schedules: List<Schedule>,
    val occurrences: List<Occurrence>,
    val openOccurrences: List<Occurrence>,
    val doneItemIds: Set<String>,
    val timeEntries: List<TimeEntry>,
    val settings: Settings,
    val daySettings: List<DaySetting>,
) {
    val itemsById: Map<String, Item> = items.associateBy { it.id }
    val projectsById: Map<String, Project> = projects.associateBy { it.id }
    val schedulesByItem: Map<String, List<Schedule>> = schedules.groupBy { it.itemId }
    val childrenByParent: Map<String, List<Item>> =
        items.mapNotNull { item -> item.parentId?.let { it to item } }.groupBy({ it.first }, { it.second })
    val entriesByOccurrence: Map<String, List<TimeEntry>> = timeEntries.groupBy { it.occurrenceId }
    private val storedByDate: Map<LocalDate, Map<String, Occurrence>> =
        occurrences.groupBy { it.date }.mapValues { (_, list) -> list.associateBy { it.itemId } }
    private val cascadeByDate: Map<LocalDate, Boolean> = daySettings.associate { it.date to it.cascadeTimes }

    fun storedOn(date: LocalDate): Map<String, Occurrence> = storedByDate[date] ?: emptyMap()

    /** Per-day cascade toggle, falling back to `settings.cascade_default`. */
    fun cascadeOn(date: LocalDate): Boolean = cascadeByDate[date] ?: settings.cascadeDefault

    fun dateOf(entry: TimeEntry): LocalDate? = OccurrenceId.parseOrNull(entry.occurrenceId)?.second
}
