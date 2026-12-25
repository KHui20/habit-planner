@file:OptIn(ExperimentalFoundationApi::class)

package com.kyle.planner.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.CalendarDay
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.CalendarRange
import com.kyle.planner.planning.DayDot
import com.kyle.planner.ui.model.Dates
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

private const val WEEK = 7
private const val MAX_CHIPS = 3
private const val CHIP_MAX_SCALE = 1.3f
private const val ADD_CLEARANCE = 88

/** Six weeks, Monday first: a tap on a day opens it, "+" (or a long press) adds to it. */
@Composable
internal fun MonthView(
    range: CalendarRange,
    selected: LocalDate,
    onOpenDay: (LocalDate) -> Unit,
    onAdd: (LocalDate) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth()) {
            DayOfWeek.entries.forEach {
                Text(
                    Dates.dayShort(it),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    softWrap = false,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        HorizontalDivider()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            range.days.chunked(WEEK).forEach { week ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
                    week.forEach { day ->
                        MonthCell(
                            day,
                            isToday = day.date == range.today,
                            isSelected = day.date == selected,
                            inMonth = day.date.month == selected.month,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onOpen = { onOpenDay(day.date) },
                            onAdd = { onAdd(day.date) },
                        )
                    }
                }
                HorizontalDivider()
            }
            Spacer(Modifier.height(ADD_CLEARANCE.dp))
        }
    }
}

@Composable
private fun MonthCell(
    day: CalendarDay,
    isToday: Boolean,
    isSelected: Boolean,
    inMonth: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit,
    onAdd: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val frame = if (isSelected) Modifier.border(2.dp, colors.primary) else Modifier
    val shade = if (inMonth) Modifier else Modifier.background(colors.surfaceContainer)
    Column(modifier.then(shade).then(frame)) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = TAP.dp)
                .combinedClickable(onClickLabel = "Open day", onLongClickLabel = "Add to this day", onLongClick = onAdd, onClick = onOpen)
                .testTag(CalendarTags.monthCell(day.date))
                .semantics {
                    contentDescription = describe(day)
                    selected = isSelected
                }.padding(horizontal = 1.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            DayNumber(day.date.day, isToday, inMonth)
            // moved and deleted rows (when shown) come last
            val chips = day.lines + day.ghosts
            Chips(chips)
            if (chips.size > MAX_CHIPS) {
                Text("+${chips.size - MAX_CHIPS}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            Dot(day.dot)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(TAP.dp)
                .clickable(onClickLabel = "Add to this day", onClick = onAdd)
                .testTag(CalendarTags.monthAdd(day.date)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(PlannerIcons.add, "Add on ${Dates.longDate(day.date)}", Modifier.size(16.dp), tint = colors.outline)
        }
    }
}

/** What a screen reader says for a cell. */
private fun describe(day: CalendarDay): String {
    val count = if (day.lines.size == 1) "1 item" else "${day.lines.size} items"
    val done = day.completion.done
    val judged = done + day.completion.missed
    val past = day.dot == DayDot.ALL_DONE || day.dot == DayDot.SOME_DONE || day.dot == DayDot.NONE_DONE
    val hidden = if (day.ghosts.isEmpty()) "" else ", ${day.ghosts.size} moved or deleted"
    return "${Dates.longDate(day.date)}, $count" + (if (past) ", $done of $judged done" else "") + hidden
}

@Composable
private fun DayNumber(
    number: Int,
    isToday: Boolean,
    inMonth: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        if (isToday) Modifier.background(colors.primary, CircleShape).padding(horizontal = 6.dp) else Modifier,
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$number",
            color =
                when {
                    isToday -> colors.onPrimary
                    inMonth -> colors.onSurface
                    else -> colors.outline
                },
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Up to three titles (D41). Their text stops growing at 1.3x, or a cell of a phone would show a letter or two. */
@Composable
private fun Chips(lines: List<CalendarLine>) {
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, CHIP_MAX_SCALE))) {
        lines.take(MAX_CHIPS).forEach { line ->
            val done = line.status == OccurrenceStatus.DONE
            val faded = done || line.status == OccurrenceStatus.SKIPPED || line.ghost != null
            Text(
                line.item.title,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .alpha(if (line.ghost != null) GREYED else 1f)
                        .background(if (faded) colors.surfaceVariant else colors.primaryContainer, RoundedCornerShape(3.dp))
                        .padding(horizontal = 2.dp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (faded) colors.onSurfaceVariant else colors.onPrimaryContainer,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** Past days: full = all done, ring = some or none done. Later days: a grey dot, larger when the day is fuller. */
@Composable
private fun Dot(dot: DayDot) {
    val colors = MaterialTheme.colorScheme
    val modifier =
        when (dot) {
            DayDot.NONE -> Modifier.size(0.dp)
            DayDot.ALL_DONE -> Modifier.size(8.dp).background(colors.primary, CircleShape)
            DayDot.SOME_DONE -> Modifier.size(8.dp).border(2.dp, colors.primary, CircleShape)
            DayDot.NONE_DONE -> Modifier.size(8.dp).border(2.dp, colors.error, CircleShape)
            DayDot.LIGHT -> Modifier.size(5.dp).background(colors.outline, CircleShape)
            DayDot.MEDIUM -> Modifier.size(8.dp).background(colors.outline, CircleShape)
            DayDot.HEAVY -> Modifier.size(11.dp).background(colors.outline, CircleShape)
        }
    Box(Modifier.padding(vertical = 2.dp).then(modifier))
}
