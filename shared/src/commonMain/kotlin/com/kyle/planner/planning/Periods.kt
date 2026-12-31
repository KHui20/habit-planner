package com.kyle.planner.planning

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.Schedule
import kotlinx.datetime.LocalDate

// How the values of a repeating item resolve on a day (D70): the day's own, else those of the series period the day is
// in, else the item's. The item holds the newest values of its series, so lists and totals read it as it is.

/** The period of the item's series that [date] is in, whether or not its rule puts a line on that day. */
fun PlanningData.periodOn(
    itemId: String,
    date: LocalDate,
): Schedule? =
    schedulesByItem[itemId]?.firstOrNull { !it.deleted && date >= it.startDate && it.endDate.let { end -> end == null || date <= end } }

/** [item] with what it has on [date]; [line] is that day's stored line, if there is one. */
fun PlanningData.itemOn(
    item: Item,
    date: LocalDate,
    line: Occurrence? = storedOn(date)[item.id],
): Item {
    val period = periodOn(item.id, date)?.values
    val day = line?.values
    return when {
        period == null -> day?.applyTo(item) ?: item
        day == null -> period.applyTo(item)
        else -> day.orElse(period).applyTo(item)
    }
}

/** Whether any line of [item] can have a reminder: the item itself, a period of its series or one of its days. */
fun PlanningData.reminds(item: Item): Boolean =
    item.reminderMinutesBefore != null ||
        schedulesByItem[item.id].orEmpty().any { it.values.reminder?.value != null } ||
        occurrences.any { it.itemId == item.id && it.values.reminder?.value != null }
