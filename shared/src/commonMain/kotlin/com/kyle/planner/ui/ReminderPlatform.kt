package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** What the phone allows for reminders, and the ways to ask for it. */
interface ReminderPlatform {
    /** No notification of the app can show. */
    val notificationsBlocked: Boolean

    /** Alarms can only be inexact, so a reminder may arrive late. */
    val exactAlarmsBlocked: Boolean

    /** Asks for the permission if it has to be asked for (Android 13+); [onResult] says whether notifications can show. */
    fun requestNotifications(onResult: (Boolean) -> Unit)

    fun openNotificationSettings()

    fun openExactAlarmSettings()
}

/** The platform's side of reminders; null where the app does not notify (desktop). */
@Composable
expect fun rememberReminderPlatform(): ReminderPlatform?

/** Stands in for the phone in UI tests. */
val LocalReminderPlatformOverride = staticCompositionLocalOf<ReminderPlatform?> { null }

@Composable
internal fun reminderPlatform(): ReminderPlatform? = LocalReminderPlatformOverride.current ?: rememberReminderPlatform()
