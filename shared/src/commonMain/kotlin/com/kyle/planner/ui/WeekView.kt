package com.kyle.planner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.planning.CalendarDay
import com.kyle.planner.planning.CalendarLine
import com.kyle.planner.planning.CalendarRange
import com.kyle.planner.planning.Ghost
import com.kyle.planner.planning.TimeMath
import com.kyle.planner.ui.model.Dates
import com.kyle.planner.ui.model.Format
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

private const val GUTTER = 44
private const val MIN_COLUMN = 80
private const val MIN_LANE = 52
private const val ALL_DAY_MAX = 152
private const val RESIZE_EDGE = 24
private const val SCROLL_EDGE = 40
private const val SCROLL_STEP = 10
private const val MORNING = 7
private const val GUTTER_MAX_SCALE = 2f
private const val COLUMN_MAX_SCALE = 1.5f
private const val DAYS = 7

/** An hour of the grid is this tall, so that half an hour is a full 48 dp target. */
internal const val HOUR = 96
internal const val TAP = 48
internal const val FADED = 0.4f

/** What the week view asks for. */
internal class WeekActions(
    val openDay: (LocalDate) -> Unit,
    val openItem: (String, LocalDate) -> Unit,
    /** A greyed moved or deleted line was tapped. */
    val ghost: (CalendarLine) -> Unit,
    /** Add on a day, at a time and length when they come from the grid. */
    val add: (LocalDate, LocalTime?, Int?) -> Unit,
    /** Drop a line on a day; a null start keeps its time. */
    val drop: (CalendarLine, LocalDate, LocalTime?, Int?) -> Unit,
    val resize: (CalendarLine, Int) -> Unit,
)

/**
 * Seven columns (Monday first) over a time grid that starts at the day start (D14), untimed lines in the all-day row.
 * On a narrow screen the columns keep a usable width and the week scrolls sideways.
 */
@Composable
internal fun WeekView(
    range: CalendarRange,
    selected: LocalDate,
    actions: WeekActions,
    short: Boolean,
) {
    val model = remember(range) { WeekModel(range) }
    val density = LocalDensity.current
    val scale = density.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gutter = GUTTER.dp * scale.coerceIn(1f, GUTTER_MAX_SCALE)
        val base = maxOf((maxWidth - gutter) / DAYS, MIN_COLUMN.dp * scale.coerceIn(1f, COLUMN_MAX_SCALE))
        val widths = model.lanes.map { maxOf(base, MIN_LANE.dp * it) }
        val lefts = widths.runningFold(0.dp) { sum, w -> sum + w }
        val sideways = rememberScrollState()
        val down =
            rememberScrollState(
                with(density) {
                    (HOUR.dp * (TimeMath.logicalMinute(LocalTime(MORNING, 0), range.dayStart) / WeekModel.MINUTES_PER_HOUR)).roundToPx()
                },
            )
        val drag = remember { WeekDrag() }
        drag.metrics =
            with(density) {
                GridMetrics(
                    model,
                    HOUR.dp.toPx() / WeekModel.MINUTES_PER_HOUR,
                    lefts.dropLast(1).map { it.toPx() },
                    widths.map { it.toPx() },
                    RESIZE_EDGE.dp.toPx(),
                    SCROLL_EDGE.dp.toPx(),
                )
            }
        drag.onDrop = { source, target -> drop(model, source, target, actions) }
        ScrollWhileDragging(drag, sideways, down)
        val column = range.days.indexOfFirst { it.date == selected }
        ShowColumn(sideways, column, range.days.firstOrNull()?.date, lefts, widths, maxWidth - gutter)
        Column(Modifier.fillMaxSize()) {
            Row {
                Box(Modifier.width(gutter))
                Row(Modifier.horizontalScroll(sideways)) {
                    range.days.forEachIndexed { i, day ->
                        Header(day, widths[i], day.date == range.today, i == column, short, actions.openDay)
                    }
                }
            }
            HorizontalDivider()
            AllDayRow(range, gutter, widths, sideways, drag, actions, short)
            HorizontalDivider()
            Row(Modifier.weight(1f).verticalScroll(down)) {
                Hours(model, gutter)
                Box(Modifier.onGloballyPositioned { drag.viewport = it }.horizontalScroll(sideways)) {
                    Grid(model, widths, lefts, drag, actions)
                }
            }
        }
    }
}

private fun drop(
    model: WeekModel,
    source: DragSource,
    target: DragTarget,
    actions: WeekActions,
) {
    val date = model.range.days[target.day].date
    val start = target.start?.let { model.timeAt(it) }
    when (source) {
        is DragSource.Empty -> actions.add(date, start, target.minutes)
        is DragSource.Move -> {
            val block = source.block
            val retimed = target.start != block.start
            if (retimed || target.day != block.day) {
                actions.drop(block.line, date, start.takeIf { retimed }, block.line.occurrence.plannedMinutes)
            }
        }
        is DragSource.Resize ->
            if (target.minutes != source.block.minutes) actions.resize(source.block.line, target.minutes)
        is DragSource.AllDay ->
            if (start != null || target.day != source.day) {
                actions.drop(source.line, date, start, target.minutes.takeIf { start != null })
            }
    }
}

@Composable
private fun ScrollWhileDragging(
    drag: WeekDrag,
    sideways: androidx.compose.foundation.ScrollState,
    down: androidx.compose.foundation.ScrollState,
) {
    val step = with(LocalDensity.current) { SCROLL_STEP.dp.toPx() }
    val direction = drag.scroll
    LaunchedEffect(direction) {
        val (x, y) = direction
        if (x != 0 || y != 0) {
            do {
                withFrameNanos { }
                val moved = sideways.scrollBy(x * step) != 0f || down.scrollBy(y * step) != 0f
                withFrameNanos { }
                drag.update()
            } while (moved)
        }
    }
}

/** Brings the selected day into view (with the day before it) when it or the week changes. */
@Composable
private fun ShowColumn(
    sideways: androidx.compose.foundation.ScrollState,
    column: Int,
    week: LocalDate?,
    lefts: List<Dp>,
    widths: List<Dp>,
    visible: Dp,
) {
    val density = LocalDensity.current
    LaunchedEffect(column, week, visible) {
        if (column < 0) return@LaunchedEffect
        with(density) {
            val left = lefts[column].roundToPx()
            val right = left + widths[column].roundToPx()
            if (left < sideways.value || right > sideways.value + visible.roundToPx()) {
                sideways.scrollTo(lefts[maxOf(column - 1, 0)].roundToPx())
            }
        }
    }
}

@Composable
private fun Header(
    day: CalendarDay,
    width: Dp,
    isToday: Boolean,
    isSelected: Boolean,
    short: Boolean,
    onOpen: (LocalDate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val header =
        Modifier
            .width(width)
            .heightIn(min = TAP.dp)
            .then(if (isSelected) Modifier.border(2.dp, colors.primary) else Modifier)
            .clickable(onClickLabel = "Open day") { onOpen(day.date) }
            .testTag(CalendarTags.weekHeader(day.date))
            .semantics {
                contentDescription = Dates.longDate(day.date)
                selected = isSelected
            }
    val name: @Composable () -> Unit = {
        Text(Dates.dayShort(day.date.dayOfWeek), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
    val number: @Composable () -> Unit = {
        Box(if (isToday) Modifier.background(colors.primary, CircleShape).padding(horizontal = 8.dp) else Modifier) {
            Text(
                "${day.date.day}",
                color = if (isToday) colors.onPrimary else colors.onSurface,
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
    if (short) {
        Row(header, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            name()
            number()
        }
    } else {
        Column(header, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            name()
            number()
        }
    }
}

@Composable
private fun AllDayRow(
    range: CalendarRange,
    gutter: Dp,
    widths: List<Dp>,
    sideways: androidx.compose.foundation.ScrollState,
    drag: WeekDrag,
    actions: WeekActions,
    short: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    // on a short screen one chip shows at a time and the rest scroll
    Row(Modifier.heightIn(max = if (short) TAP.dp else ALL_DAY_MAX.dp).verticalScroll(rememberScrollState())) {
        Text(
            "all-day",
            Modifier.width(gutter).padding(start = 2.dp, top = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Clip,
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
        )
        Row(Modifier.horizontalScroll(sideways).height(IntrinsicSize.Min)) {
            range.days.forEachIndexed { index, day ->
                val over = drag.target?.let { it.start == null && it.day == index } == true
                Column(
                    Modifier
                        .width(widths[index])
                        .heightIn(min = TAP.dp)
                        .fillMaxHeight()
                        .background(if (over) colors.secondaryContainer else colors.surface)
                        .clickable(onClickLabel = "Add an all-day item") { actions.add(day.date, null, null) }
                        .testTag(CalendarTags.weekAllDay(day.date)),
                ) {
                    day.untimed.forEach { line -> key(line.item.id) { AllDayChip(line, index, drag, actions, short) } }
                    day.ghosts.forEach { line -> key(line.ghost, line.item.id) { GhostChip(line, actions.ghost, short) } }
                }
            }
        }
    }
}

@Composable
private fun AllDayChip(
    line: CalendarLine,
    day: Int,
    drag: WeekDrag,
    actions: WeekActions,
    short: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val current by rememberUpdatedState(line)
    val listener = remember(drag, day) { drag.listener { DragSource.AllDay(day, current) } }
    val done = line.status == OccurrenceStatus.DONE
    val faded = done || line.status == OccurrenceStatus.SKIPPED
    val dragged = drag.source.let { it is DragSource.AllDay && it.day == day && it.line.item.id == line.item.id }
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TAP.dp)
            .alpha(if (dragged) FADED else 1f)
            .onGloballyPositioned { coordinates[0] = it }
            .clickable(onClickLabel = "Open details") { actions.openItem(line.item.id, line.occurrence.date) }
            .calendarDrag(listener, { coordinates[0] }, { listener })
            .testTag(CalendarTags.allDayChip(line.item.id, line.occurrence.date))
            .padding(1.dp)
            .background(if (faded) colors.surfaceVariant else colors.primaryContainer, RoundedCornerShape(4.dp))
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            line.item.title,
            maxLines = if (short) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            textDecoration = if (done) TextDecoration.LineThrough else null,
            color = if (faded) colors.onSurfaceVariant else colors.onPrimaryContainer,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** A moved or deleted line: greyed, with its time if it had one, and never dragged. */
@Composable
private fun GhostChip(
    line: CalendarLine,
    onTap: (CalendarLine) -> Unit,
    short: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val kind = if (line.ghost == Ghost.DELETED) "Deleted" else "Moved"
    val label = listOfNotNull(line.occurrence.plannedStart?.let { Format.time(it) }, line.item.title, "($kind)").joinToString(" ")
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TAP.dp)
            .alpha(GREYED)
            .clickable(onClickLabel = if (line.ghost == Ghost.DELETED) "Restore" else "Undo move") { onTap(line) }
            .testTag(CalendarTags.ghostChip(line.item.id, line.occurrence.date))
            .padding(1.dp)
            .background(colors.surfaceVariant, RoundedCornerShape(4.dp))
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            label,
            maxLines = if (short) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
