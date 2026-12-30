package com.kyle.planner.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The few icons the app uses, as 24 dp vector paths (no icon library is bundled). */
object PlannerIcons {
    private const val SIZE = 24f

    private fun icon(
        name: String,
        path: String,
    ): ImageVector =
        ImageVector
            .Builder(name, SIZE.dp, SIZE.dp, SIZE, SIZE)
            .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
            .build()

    val chevronLeft: ImageVector = icon("ChevronLeft", "M15.41,7.41L14,6l-6,6 6,6 1.41,-1.41L10.83,12z")
    val chevronRight: ImageVector = icon("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")
    val add: ImageVector = icon("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
    val play: ImageVector = icon("Play", "M8,5v14l11,-7z")
    val stop: ImageVector = icon("Stop", "M6,6h12v12H6z")
    val more: ImageVector =
        icon(
            "More",
            "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 " +
                "-0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    val dragHandle: ImageVector = icon("DragHandle", "M20,9H4v2h16V9zM4,15h16v-2H4v2z")
    val today: ImageVector =
        icon(
            "Today",
            "M20,3h-1V1h-2v2H7V1H5v2H4c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2z" +
                "M20,21H4V8h16v13z",
        )
    val list: ImageVector =
        icon("List", "M3,13h2v-2H3v2zM3,17h2v-2H3v2zM3,9h2V7H3v2zM7,13h14v-2H7v2zM7,17h14v-2H7v2zM7,7v2h14V7H7z")
    val chart: ImageVector = icon("Chart", "M5,9.2h3V19H5zM10.6,5h2.8v14h-2.8zM16.2,13H19v6h-2.8z")
    val tune: ImageVector =
        icon(
            "Tune",
            "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10z" +
                "M15,9h2V7h4V5h-4V3h-2v6z",
        )
    val undo: ImageVector =
        icon(
            "Undo",
            "M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5" +
                "l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z",
        )
    val redo: ImageVector =
        icon(
            "Redo",
            "M18.4,10.6C16.55,8.99 14.15,8 11.5,8c-4.65,0 -8.58,3.03 -9.96,7.22L3.9,16c1.05,-3.19 4.05,-5.5 7.6,-5.5 1.95,0 " +
                "3.73,0.72 5.12,1.88L13,16h9V7l-3.6,3.6z",
        )
    val back: ImageVector = icon("Back", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    val tomorrow: ImageVector = icon("Tomorrow", "M12,4l-1.41,1.41L16.17,11H4v2h12.17l-5.58,5.59L12,20l8,-8z")
    val expandMore: ImageVector = icon("ExpandMore", "M16.59,8.59L12,13.17 7.41,8.59 6,10l6,6 6,-6z")

    /** The arrow that folds a list away: right while it is hidden, down while it is shown (D65). */
    fun fold(shown: Boolean): ImageVector = if (shown) expandMore else chevronRight
}
