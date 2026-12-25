package com.kyle.planner.ui.model

import com.kyle.planner.planning.ReminderNotice

/** Texts of reminders (T-023). */
object ReminderMessages {
    const val NOTIFICATIONS_OFF =
        "Notifications are off for Planner, so reminders will not show. Allow them under Settings › Reminders."

    /** The reminder setting of an item: null = off, 0 = at the start time. */
    fun setting(minutesBefore: Int?): String =
        when (minutesBefore) {
            null -> "Off"
            0 -> "At start"
            else -> "$minutesBefore min before"
        }

    /** The line under the item's title in its notification. */
    fun body(notice: ReminderNotice): String =
        if (notice.minutesBefore == 0) "Starts now (${Format.time(notice.start)})" else "Starts at ${Format.time(notice.start)}"
}
