package com.kyle.planner.ui

import androidx.compose.runtime.Composable

/** Settings › Reminders (phone only): whether notifications show, and whether they are on time. */
@Composable
internal fun ReminderSettings() {
    val phone = reminderPlatform() ?: return
    SectionHeader("Reminders")
    val off = phone.notificationsBlocked
    SettingRow(
        "Notifications",
        if (off) "Off" else "On",
        if (off) "Reminders cannot show. Tap to allow notifications" else "Set a reminder on an item's page",
        UiTags.REMINDER_NOTIFICATIONS,
        phone::openNotificationSettings,
    )
    val late = phone.exactAlarmsBlocked
    SettingRow(
        "Exact alarms",
        if (late) "Off" else "On",
        if (late) "Reminders may arrive late. Tap to allow “Alarms & reminders”" else "Reminders ring at their time",
        UiTags.REMINDER_EXACT,
        phone::openExactAlarmSettings,
    )
}
