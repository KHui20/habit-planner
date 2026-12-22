package com.kyle.planner.ui

import androidx.compose.runtime.Composable

/** Routes the system Back gesture to [onBack] while [enabled] (Android); a no-op on the desktop. */
@Composable
expect fun SystemBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
)
