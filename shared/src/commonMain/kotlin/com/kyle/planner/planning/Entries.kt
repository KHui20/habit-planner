package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.Schedule
import kotlinx.datetime.LocalDate

/** The lines on a day: scheduled items (stored or virtual) plus stored ad-hoc lines. */
object Entries {
    fun on(
        data: PlanningData,
        date: LocalDate,
    ): List<PlanEntry> {
        val stored = data.storedOn(date)
        val removed = data.removedOn(date)
        val scheduled =
            data.items
                .filter { !it.archived && it.id !in removed }
                .mapNotNull { item -> scheduleOn(data, item.id, date)?.let { item to it } }
        val fromSchedules =
            scheduled.map { (item, schedule) ->
                val occurrence = stored[item.id]
                if (occurrence != null) {
                    PlanEntry(item, occurrence, true, schedule)
                } else {
                    PlanEntry(item, virtual(item, date), false, schedule)
                }
            }
        val scheduledIds = scheduled.mapTo(LinkedHashSet()) { it.first.id }
        val unscheduled =
            stored.values
                .filter { it.itemId !in scheduledIds }
                .mapNotNull { occ -> data.itemsById[occ.itemId]?.let { PlanEntry(it, occ, true, null) } }
        return fromSchedules + unscheduled
    }

    fun of(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ): PlanEntry? = on(data, date).firstOrNull { it.item.id == itemId }

    fun scheduleOn(
        data: PlanningData,
        itemId: String,
        date: LocalDate,
    ): Schedule? = data.schedulesByItem[itemId]?.firstOrNull { Recurrences.occursOn(it, date) }

    /** The not-yet-stored occurrence of a scheduled item: only its default time frame. */
    fun virtual(
        item: Item,
        date: LocalDate,
    ): Occurrence = Occurrence(item.id, date, plannedStart = item.defaultStartTime, plannedMinutes = item.defaultMinutes)

    fun storedEntry(
        data: PlanningData,
        item: Item,
        occurrence: Occurrence,
    ): PlanEntry = PlanEntry(item, occurrence, true, scheduleOn(data, item.id, occurrence.date))
}
