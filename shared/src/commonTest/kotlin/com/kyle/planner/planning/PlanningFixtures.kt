package com.kyle.planner.planning

import com.kyle.planner.domain.DaySetting
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.PushedLine
import com.kyle.planner.domain.Recurrence
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.TimeEntry
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.DateTimeUnit

/** Monday 2026-12-21. */
internal val MON = LocalDate(2026, 12, 21)
internal val TUE = MON.plus(1, DateTimeUnit.DAY)

internal fun at(
    h: Int,
    m: Int = 0,
) = LocalTime(h, m)

internal fun task(
    id: String,
    sortKey: String = id,
    parentId: String? = null,
    kind: ItemKind = ItemKind.TASK,
    defaultStart: LocalTime? = null,
    defaultMinutes: Int? = null,
) = Item(id, kind, "Item $id", parentId = parentId, sortKey = sortKey, defaultStartTime = defaultStart, defaultMinutes = defaultMinutes)

internal fun habit(
    id: String,
    sortKey: String = id,
) = task(id, sortKey, kind = ItemKind.HABIT)

internal fun line(
    itemId: String,
    date: LocalDate = MON,
    start: LocalTime? = null,
    minutes: Int? = null,
    status: OccurrenceStatus = OccurrenceStatus.OPEN,
    sortKey: String = itemId,
    movedTo: LocalDate? = null,
    pushed: List<PushedLine> = emptyList(),
    offset: Int = 0,
) = Occurrence(
    itemId,
    date,
    status,
    movedTo,
    start,
    minutes,
    offset,
    sortKey,
    pushed = pushed,
)

internal fun daily(
    itemId: String,
    from: LocalDate = LocalDate(2026, 12, 1),
    rule: Recurrence = Recurrence.Daily,
    end: LocalDate? = null,
) = Schedule("s-$itemId", itemId, rule, from, end)

/** A [PlanningData] snapshot built from lists; open and done lookups are derived like the store does. */
internal fun planningData(
    items: List<Item>,
    occurrences: List<Occurrence> = emptyList(),
    schedules: List<Schedule> = emptyList(),
    settings: Settings = Settings(),
    cascadeOff: List<LocalDate> = emptyList(),
    entries: List<TimeEntry> = emptyList(),
) = PlanningData(
    items = items,
    projects = emptyList(),
    schedules = schedules,
    occurrences = occurrences,
    openOccurrences = occurrences.filter { it.status == OccurrenceStatus.OPEN },
    doneItemIds = occurrences.filter { it.status == OccurrenceStatus.DONE }.mapTo(LinkedHashSet()) { it.itemId },
    timeEntries = entries,
    settings = settings,
    daySettings = cascadeOff.map { DaySetting(it, false) },
)

/** The day's lines as (item id, start, minutes) after applying [changed] over the data's stored lines. */
internal fun List<Occurrence>.starts(): Map<String, LocalTime?> = associate { it.itemId to it.plannedStart }
