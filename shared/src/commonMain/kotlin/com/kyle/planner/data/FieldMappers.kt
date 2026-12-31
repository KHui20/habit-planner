package com.kyle.planner.data

import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.TimeEntry
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** A period's or a day's number that says "none", where NULL means "as the item". */
internal const val NONE_NUMBER = -1

/** Synced fields of one entity: column -> JSON value, in column order. */
typealias Fields = Map<Column, JsonElement>

// The v3 fields are written only once they hold a value: a row that never had one is logged as before.
// (Clearing one of them again is logged: see Writer.WriteScope.putChanged.)

fun Project.toFields(): Fields =
    linkedMapOf(
        ProjectSpec.name to JsonPrimitive(name),
        ProjectSpec.color to JsonPrimitive(color),
        ProjectSpec.archived to JsonPrimitive(archived),
        ProjectSpec.sortKey to JsonPrimitive(sortKey),
        ProjectSpec.deleted to JsonPrimitive(deleted),
    ) +
        listOfNotNull(
            externalId?.let { ProjectSpec.externalId to JsonPrimitive(it) },
            notes?.let { ProjectSpec.notes to JsonPrimitive(it) },
        )

fun Item.toFields(): Fields =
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
    ) +
        listOfNotNull(
            externalId?.let { ItemSpec.externalId to JsonPrimitive(it) },
            doneOverride?.let { ItemSpec.doneOverride to JsonPrimitive(it) },
            reminderMinutesBefore?.let { ItemSpec.reminderMinutesBefore to JsonPrimitive(it) },
        )

fun Schedule.toFields(): Fields =
    linkedMapOf(
        ScheduleSpec.itemId to JsonPrimitive(itemId),
        ScheduleSpec.rule to RecurrenceJson.encode(rule),
        ScheduleSpec.startDate to JsonPrimitive(startDate.toString()),
        ScheduleSpec.endDate to JsonPrimitive(endDate?.toString()),
        ScheduleSpec.deleted to JsonPrimitive(deleted),
    ) +
        listOfNotNull(
            values.title?.let { ScheduleSpec.title to JsonPrimitive(it) },
            values.notes?.let { ScheduleSpec.notes to JsonPrimitive(it) },
            values.start?.let { ScheduleSpec.defaultStartTime to JsonPrimitive(it.value?.toString().orEmpty()) },
            values.minutes?.let { ScheduleSpec.defaultMinutes to JsonPrimitive(it.value ?: NONE_NUMBER) },
            values.reminder?.let { ScheduleSpec.reminderMinutesBefore to JsonPrimitive(it.value ?: NONE_NUMBER) },
            values.target?.let { ScheduleSpec.targetMinutes to JsonPrimitive(it.value ?: NONE_NUMBER) },
        )

fun Occurrence.toFields(): Fields =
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
    ) +
        listOfNotNull(
            values.title?.let { OccurrenceSpec.title to JsonPrimitive(it) },
            values.notes?.let { OccurrenceSpec.notes to JsonPrimitive(it) },
            values.reminder?.let { OccurrenceSpec.reminderMinutesBefore to JsonPrimitive(it.value ?: NONE_NUMBER) },
            values.target?.let { OccurrenceSpec.targetMinutes to JsonPrimitive(it.value ?: NONE_NUMBER) },
        )

fun TimeEntry.toFields(): Fields =
    linkedMapOf(
        TimeEntrySpec.occurrenceId to JsonPrimitive(occurrenceId),
        TimeEntrySpec.startedAt to JsonPrimitive(startedAt.toEpochMilliseconds()),
        TimeEntrySpec.endedAt to JsonPrimitive(endedAt?.toEpochMilliseconds()),
        TimeEntrySpec.manual to JsonPrimitive(manual),
        TimeEntrySpec.deleted to JsonPrimitive(deleted),
    )

fun Settings.toFields(): Fields =
    linkedMapOf(
        SettingsSpec.dayStart to JsonPrimitive(dayStart.toString()),
        SettingsSpec.cascadeDefault to JsonPrimitive(cascadeDefault),
        SettingsSpec.timeZone to JsonPrimitive(timeZoneId),
    )
