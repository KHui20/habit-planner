package com.kyle.planner.domain

import kotlinx.datetime.LocalTime

/** A value set for some days of a series; a null [value] is "none" there (no start time, no reminder, ...). */
data class Pinned<T>(
    val value: T?,
)

/**
 * What a period of a series, or one day of it, holds instead of the item's own values (D70). A field left null is not
 * set here. A change to a repeating item is one of these too: the fields it sets.
 */
data class SeriesValues(
    val title: String? = null,
    val notes: String? = null,
    val start: Pinned<LocalTime>? = null,
    val minutes: Pinned<Int>? = null,
    val reminder: Pinned<Int>? = null,
    val target: Pinned<Int>? = null,
) {
    val isEmpty: Boolean get() = this == NONE

    /** These values, and [other]'s for the fields not set here. */
    fun orElse(other: SeriesValues): SeriesValues =
        SeriesValues(
            title ?: other.title,
            notes ?: other.notes,
            start ?: other.start,
            minutes ?: other.minutes,
            reminder ?: other.reminder,
            target ?: other.target,
        )

    /** These values without the fields [change] sets. */
    fun without(change: SeriesValues): SeriesValues =
        SeriesValues(
            title.takeIf { change.title == null },
            notes.takeIf { change.notes == null },
            start.takeIf { change.start == null },
            minutes.takeIf { change.minutes == null },
            reminder.takeIf { change.reminder == null },
            target.takeIf { change.target == null },
        )

    /** Start time and length: a day keeps these in its own planned time, not here. */
    val time: SeriesValues get() = SeriesValues(start = start, minutes = minutes)

    val withoutTime: SeriesValues get() = copy(start = null, minutes = null)

    /** [item] as it is where these values hold. */
    fun applyTo(item: Item): Item =
        if (isEmpty) {
            item
        } else {
            item.copy(
                title = title ?: item.title,
                notes = notes ?: item.notes,
                defaultStartTime = if (start != null) start.value else item.defaultStartTime,
                defaultMinutes = if (minutes != null) minutes.value else item.defaultMinutes,
                reminderMinutesBefore = if (reminder != null) reminder.value else item.reminderMinutesBefore,
                targetMinutes = if (target != null) target.value else item.targetMinutes,
            )
        }

    /** What [item] has now for the fields this sets. */
    fun currentIn(item: Item): SeriesValues =
        SeriesValues(
            title?.let { item.title },
            notes?.let { item.notes },
            start?.let { Pinned(item.defaultStartTime) },
            minutes?.let { Pinned(item.defaultMinutes) },
            reminder?.let { Pinned(item.reminderMinutesBefore) },
            target?.let { Pinned(item.targetMinutes) },
        )

    companion object {
        val NONE = SeriesValues()
    }
}
