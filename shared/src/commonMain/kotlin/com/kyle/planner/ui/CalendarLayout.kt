package com.kyle.planner.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val SHORT_BELOW = 480.dp
private val WIDE_FROM = 600.dp

/**
 * How the calendar stacks its controls. On a short screen (a phone on its side) they share a row, so that the time
 * grid keeps some height.
 */
internal enum class CalendarLayout {
    TALL,

    /** Short and narrow: the two switches share a row. */
    SHORT,

    /** Short and wide: the switches and the title share a row. */
    SHORT_WIDE,
    ;

    val short: Boolean get() = this != TALL

    /** Space at the sides of a switch: less when it shares its row. */
    val switchMargin: Dp get() = if (short) 4.dp else 16.dp

    /** Space beside a word inside its segment: none in a shared row, where "Calendar" would be cut at large text. */
    val switchPadding: Dp get() = if (short) 0.dp else 4.dp

    companion object {
        fun of(
            width: Dp,
            height: Dp,
        ): CalendarLayout =
            when {
                height >= SHORT_BELOW -> TALL
                width >= WIDE_FROM -> SHORT_WIDE
                else -> SHORT
            }
    }
}

/** What the calendar takes from the Today tab around it. */
internal class CalendarFrame(
    val layout: CalendarLayout,
    /** The List | Calendar switch, for a layout in which the calendar places it. */
    val modeSwitch: @Composable (Modifier) -> Unit,
    /** The day's title and actions, for a layout in which they share the calendar's row. */
    val dayBar: @Composable (Modifier) -> Unit,
)
