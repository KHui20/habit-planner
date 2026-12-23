package com.kyle.planner.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import com.kyle.planner.domain.Item
import com.kyle.planner.domain.Schedule
import com.kyle.planner.planning.ProjectTree
import com.kyle.planner.ui.model.Format
import com.kyle.planner.ui.model.PlanRow
import com.kyle.planner.ui.model.planRows
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/** The list without [id] if it has it, else with it (which subtasks are unfolded). */
internal fun List<String>.toggled(id: String): List<String> = if (id in this) this - id else this + id

/** Builds the rows of some of the projects (or of the habits) as the Plan list shows them on [today]. */
internal fun rowBuilder(
    items: List<Item>,
    schedules: List<Schedule>,
    today: LocalDate,
    expanded: Set<String>,
    hidden: Set<String>,
): (List<ProjectTree>, List<Item>) -> List<PlanRow> {
    val rules = schedules.filter { it.endDate == null || it.endDate >= today }.associate { it.itemId to it.rule }
    val titles = items.associate { it.id to it.title }
    return { trees, habits -> planRows(trees, habits, expanded, { Format.repeat(rules[it.id]) }, { titles[it] }, hidden) }
}

/**
 * A modifier for the block that is to start at the top of the list: once it and the list are laid out, the list is
 * scrolled there, one time only (coming back from an item keeps the user's own place).
 */
@Composable
internal fun scrollToTop(
    scroll: ScrollState,
    focus: String?,
    listTop: () -> Float?,
): Modifier {
    var done by rememberSaveable(focus) { mutableStateOf(focus == null) }
    var blockTop by remember { mutableStateOf<Float?>(null) }
    val top = listTop()
    LaunchedEffect(blockTop, top) {
        val block = blockTop
        if (!done && block != null && top != null) {
            done = true
            scroll.scrollTo(scroll.value + (block - top).roundToInt())
        }
    }
    return if (done) Modifier else Modifier.onGloballyPositioned { blockTop = it.positionInWindow().y }
}
