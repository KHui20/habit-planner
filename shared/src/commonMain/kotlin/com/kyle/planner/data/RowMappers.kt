package com.kyle.planner.data

import com.kyle.planner.db.Time_entry
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.ItemKind
import com.kyle.planner.domain.Occurrence
import com.kyle.planner.domain.OccurrenceId
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.domain.Pinned
import com.kyle.planner.domain.Project
import com.kyle.planner.domain.Schedule
import com.kyle.planner.domain.SeriesValues
import com.kyle.planner.domain.Settings
import com.kyle.planner.domain.TimeEntry
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant
import com.kyle.planner.db.Item as ItemRow
import com.kyle.planner.db.Occurrence as OccurrenceRow
import com.kyle.planner.db.Project as ProjectRow
import com.kyle.planner.db.Schedule as ScheduleRow
import com.kyle.planner.db.Settings as SettingsRow

// Table row -> domain object. Rows are normalised on read (merged state may be imperfect).

fun ProjectRow.toDomain(): Project = Project(id, name, color, archived, sort_key, deleted, external_id, notes)

fun ItemRow.toDomain(): Item =
    Item(
        id = id,
        kind = ItemKind.valueOf(kind),
        title = title,
        notes = notes,
        projectId = project_id,
        parentId = parent_id?.takeUnless { it == id },
        priority = priority.toInt().coerceIn(Item.PRIORITY_NONE, Item.PRIORITY_HIGHEST),
        dueDate = due_date?.let { LocalDate.parse(it) },
        defaultStartTime = default_start_time?.let { LocalTime.parse(it) },
        defaultMinutes = default_minutes?.toInt(),
        targetMinutes = target_minutes?.toInt(),
        sortKey = sort_key,
        archived = archived,
        deleted = deleted,
        externalId = external_id,
        doneOverride = done_override,
        reminderMinutesBefore = reminder_minutes_before?.coerceIn(0L, Item.MAX_REMINDER_MINUTES.toLong())?.toInt(),
    )

/** Null when the row is incomplete (a merge can leave a schedule row without item, start or valid rule). */
fun ScheduleRow.toDomainOrNull(): Schedule? {
    val decoded = RecurrenceJson.decodeOrNull(rule)
    if (item_id == null || start_date == null || decoded == null) return null
    return Schedule(
        id = id,
        itemId = item_id,
        rule = decoded,
        startDate = LocalDate.parse(start_date),
        endDate = end_date?.let { LocalDate.parse(it) },
        deleted = deleted,
        values =
            SeriesValues(
                title,
                notes,
                default_start_time?.let { text -> Pinned(text.takeIf { it.isNotEmpty() }?.let { LocalTime.parse(it) }) },
                default_minutes?.let { pinned(it) },
                reminder_minutes_before?.let { pinnedReminder(it) },
                target_minutes?.let { pinned(it) },
            ),
    )
}

fun OccurrenceRow.toDomain(): Occurrence =
    Occurrence(
        itemId = item_id,
        date = LocalDate.parse(date),
        status = OccurrenceStatus.valueOf(status),
        movedTo = moved_to?.let { LocalDate.parse(it) },
        plannedStart = planned_start?.let { LocalTime.parse(it) },
        plannedMinutes = planned_minutes?.toInt(),
        startDayOffset = start_day_offset.toInt().coerceAtLeast(0),
        sortKey = sort_key,
        completedAt = completed_at?.let { Instant.fromEpochMilliseconds(it) },
        pushed = PushedJson.decodeOrNull(pushed) ?: emptyList(),
        deleted = deleted,
        values =
            SeriesValues(
                title,
                notes,
                reminder = reminder_minutes_before?.let { pinnedReminder(it) },
                target = target_minutes?.let { pinned(it) },
            ),
    )

private fun pinned(stored: Long): Pinned<Int> = Pinned(stored.takeIf { it >= 0 }?.toInt())

private fun pinnedReminder(stored: Long): Pinned<Int> =
    Pinned(stored.takeIf { it >= 0 }?.coerceAtMost(Item.MAX_REMINDER_MINUTES.toLong())?.toInt())

/** The default (unstored) occurrence for an occurrence id. */
fun virtualOccurrence(id: String): Occurrence {
    val (itemId, date) = OccurrenceId.parse(id)
    return Occurrence(itemId, date)
}

/** Null when the row is incomplete; an end before the start is read as the start. */
fun Time_entry.toDomainOrNull(): TimeEntry? {
    if (occurrence_id == null || started_at == null) return null
    return TimeEntry(
        id = id,
        occurrenceId = occurrence_id,
        startedAt = Instant.fromEpochMilliseconds(started_at),
        endedAt = ended_at?.let { Instant.fromEpochMilliseconds(maxOf(it, started_at)) },
        manual = manual,
        deleted = deleted,
    )
}

fun SettingsRow.toDomain(): Settings = Settings(LocalTime.parse(day_start), cascade_default, time_zone)
