package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.TimeEntry
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

// Domain object -> synced fields (column -> JSON value), in column order.

fun Project.toFields(): Map<Column, JsonElement> =
    linkedMapOf(
        ProjectSpec.name to JsonPrimitive(name),
        ProjectSpec.color to JsonPrimitive(color),
        ProjectSpec.archived to JsonPrimitive(archived),
        ProjectSpec.sortKey to JsonPrimitive(sortKey),
        ProjectSpec.deleted to JsonPrimitive(deleted),
    )

fun Item.toFields(): Map<Column, JsonElement> =
    linkedMapOf(
        ItemSpec.kind to JsonPrimitive(kind.name),
        ItemSpec.title to JsonPrimitive(title),
        ItemSpec.notes to JsonPrimitive(notes),
        ItemSpec.projectId to JsonPrimitive(projectId),
        ItemSpec.parentId to JsonPrimitive(parentId),
        ItemSpec.priority to JsonPrimitive(priority),
        ItemSpec.dueDate to JsonPrimitive(dueDate?.toString()),
        ItemSpec.defaultStartTime to JsonPrimitive(defaultStartTime?.toString()),
        ItemSpec.defaultMinutes to JsonPrimitive(defaultMinutes),
        ItemSpec.targetMinutes to JsonPrimitive(targetMinutes),
        ItemSpec.sortKey to JsonPrimitive(sortKey),
        ItemSpec.archived to JsonPrimitive(archived),
        ItemSpec.deleted to JsonPrimitive(deleted),
    )

fun Schedule.toFields(): Map<Column, JsonElement> =
    linkedMapOf(
        ScheduleSpec.itemId to JsonPrimitive(itemId),
        ScheduleSpec.rule to RecurrenceJson.encode(rule),
        ScheduleSpec.startDate to JsonPrimitive(startDate.toString()),
        ScheduleSpec.endDate to JsonPrimitive(endDate?.toString()),
        ScheduleSpec.deleted to JsonPrimitive(deleted),
    )

fun Occurrence.toFields(): Map<Column, JsonElement> =
    linkedMapOf(
        OccurrenceSpec.status to JsonPrimitive(status.name),
        OccurrenceSpec.movedTo to JsonPrimitive(movedTo?.toString()),
        OccurrenceSpec.plannedStart to JsonPrimitive(plannedStart?.toString()),
        OccurrenceSpec.plannedMinutes to JsonPrimitive(plannedMinutes),
        OccurrenceSpec.startDayOffset to JsonPrimitive(startDayOffset),
        OccurrenceSpec.sortKey to JsonPrimitive(sortKey),
        OccurrenceSpec.completedAt to JsonPrimitive(completedAt?.toEpochMilliseconds()),
        OccurrenceSpec.pushed to PushedJson.encode(pushed),
        OccurrenceSpec.deleted to JsonPrimitive(deleted),
    )

fun TimeEntry.toFields(): Map<Column, JsonElement> =
    linkedMapOf(
        TimeEntrySpec.occurrenceId to JsonPrimitive(occurrenceId),
        TimeEntrySpec.startedAt to JsonPrimitive(startedAt.toEpochMilliseconds()),
        TimeEntrySpec.endedAt to JsonPrimitive(endedAt?.toEpochMilliseconds()),
        TimeEntrySpec.manual to JsonPrimitive(manual),
        TimeEntrySpec.deleted to JsonPrimitive(deleted),
    )

fun Settings.toFields(): Map<Column, JsonElement> =
    linkedMapOf(
        SettingsSpec.dayStart to JsonPrimitive(dayStart.toString()),
        SettingsSpec.cascadeDefault to JsonPrimitive(cascadeDefault),
        SettingsSpec.timeZone to JsonPrimitive(timeZoneId),
    )
