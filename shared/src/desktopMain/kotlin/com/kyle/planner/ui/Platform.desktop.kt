package com.kyle.planner.ui

import androidx.compose.runtime.Composable

/** The desktop has no system Back gesture; the item page has its own back arrow. */
@Composable
actual fun SystemBackHandler(
    enabled: Boolean,
    onBack: () -> Unit,
) = Unit
