package com.kyle.planner.ui

import androidx.compose.runtime.Composable

/** The desktop app does not notify; an item's reminder can still be set there. */
@Composable
actual fun rememberReminderPlatform(): ReminderPlatform? = null
