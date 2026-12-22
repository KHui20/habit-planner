package com.kyle.planner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF00696B),
        onPrimary = Color.White,
        primaryContainer = Color(0xFF9CF1F2),
        onPrimaryContainer = Color(0xFF002020),
        secondary = Color(0xFF4A6363),
        secondaryContainer = Color(0xFFCCE8E7),
        tertiary = Color(0xFF8B5000),
        tertiaryContainer = Color(0xFFFFDCBE),
        background = Color(0xFFFAFDFC),
        surface = Color(0xFFFAFDFC),
        surfaceVariant = Color(0xFFDAE5E4),
        error = Color(0xFFBA1A1A),
        outline = Color(0xFF6F7979),
        surfaceContainer = Color(0xFFEEF1F0),
        surfaceContainerHigh = Color(0xFFE8ECEB),
        surfaceContainerHighest = Color(0xFFE3E6E5),
        surfaceContainerLow = Color(0xFFF4F7F6),
        surfaceContainerLowest = Color.White,
    )

private val Dark: ColorScheme =
    darkColorScheme(
        primary = Color(0xFF80D4D5),
        onPrimary = Color(0xFF003738),
        primaryContainer = Color(0xFF004F51),
        onPrimaryContainer = Color(0xFF9CF1F2),
        secondary = Color(0xFFB0CCCB),
        secondaryContainer = Color(0xFF324B4B),
        tertiary = Color(0xFFFFB870),
        tertiaryContainer = Color(0xFF6A3C00),
        background = Color(0xFF191C1C),
        surface = Color(0xFF191C1C),
        surfaceVariant = Color(0xFF3F4948),
        error = Color(0xFFFFB4AB),
        outline = Color(0xFF889392),
        surfaceContainer = Color(0xFF212525),
        surfaceContainerHigh = Color(0xFF2B2F2F),
        surfaceContainerHighest = Color(0xFF363A39),
        surfaceContainerLow = Color(0xFF1D2120),
        surfaceContainerLowest = Color(0xFF0E1212),
    )

/** The app's teal Material 3 theme, light or dark (follows the system unless [dark] is given). */
@Composable
fun PlannerTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
