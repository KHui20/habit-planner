package com.kyle.planner.ui

import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.datetime.LocalDate

/** The four bottom-bar tabs; [tag] is the test tag of the tab's bar item. */
enum class Tab(
    val label: String,
    val tag: String,
) {
    TODAY("Today", UiTags.NAV_TODAY),
    PLAN("Plan", UiTags.NAV_PLAN),
    STATS("Stats", UiTags.NAV_STATS),
    SETTINGS("Settings", UiTags.NAV_SETTINGS),
    ;

    val icon: ImageVector
        get() =
            when (this) {
                TODAY -> PlannerIcons.today
                PLAN -> PlannerIcons.list
                STATS -> PlannerIcons.chart
                SETTINGS -> PlannerIcons.tune
            }
}

/** One page on the back stack, shown over the tabs; Back leaves the top one. */
sealed interface Page

/** An item-detail page: the item and the day it was opened from (Back returns there). */
data class DetailRef(
    val itemId: String,
    val date: LocalDate,
) : Page

/** The Plan tab scrolled to one project, opened from the project name in an item's path (D43). */
data class ProjectRef(
    val projectId: String,
) : Page
