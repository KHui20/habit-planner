package com.kyle.planner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyle.planner.domain.OccurrenceStatus
import com.kyle.planner.ui.model.CalendarGrid
import com.kyle.planner.ui.model.Format
import kotlin.math.roundToInt

private const val TWO_LINES = 45
private const val TALL = 60
private const val PREVIEW_ALPHA = 0.7f

@Composable
internal fun Hours(
    model: WeekModel,
    gutter: Dp,
) {
    Column(Modifier.width(gutter)) {
        repeat(model.hours) { hour ->
            Text(
                Format.time(model.timeAt(hour * WeekModel.MINUTES_PER_HOUR)),
                Modifier.height(HOUR.dp).padding(start = 2.dp),
                maxLines = 1,
                overflow = TextOverflow.Clip,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
internal fun Grid(
    model: WeekModel,
    widths: List<Dp>,
    lefts: List<Dp>,
    drag: WeekDrag,
    actions: WeekActions,
) {
    val colors = MaterialTheme.colorScheme
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentModel by rememberUpdatedState(model)
    val currentActions by rememberUpdatedState(actions)
    val today = model.range.days.indexOfFirst { it.date == model.range.today }
    val listener =
        remember(drag) {
            drag.listener { at ->
                val hit = drag.metrics.hit(at)
                when {
                    hit == null -> DragSource.Empty(drag.metrics.column(at.x))
                    hit.second -> DragSource.Resize(hit.first)
                    else -> DragSource.Move(hit.first)
                }
            }
        }
    Box(
        Modifier
            .size(lefts.last(), HOUR.dp * model.hours)
            .drawBehind {
                drawGrid(colors, lefts.map { it.toPx() }, today)
            }.onGloballyPositioned {
                coordinates[0] = it
                drag.grid = it
            }.calendarDrag(drag, { coordinates[0] }, { listener })
            .pointerInput(drag) {
                detectTapGestures { at ->
                    val days = currentModel.range.days
                    val (start, minutes) = CalendarGrid.tapSlot(at.y / drag.metrics.minutePx, currentModel.range.dayStart)
                    currentActions.add(days[drag.metrics.column(at.x)].date, currentModel.timeAt(start), minutes)
                }
            }.testTag(CalendarTags.WEEK_GRID),
    ) {
        model.blocks.forEach { block ->
            key(block.id, block.date) {
                val width = widths[block.day] / block.lane.lanes
                val dragged =
                    when (val source = drag.source) {
                        is DragSource.Move -> source.block.id == block.id && source.block.date == block.date
                        is DragSource.Resize -> source.block.id == block.id && source.block.date == block.date
                        else -> false
                    }
                BlockBox(
                    model,
                    block,
                    Modifier
                        .offset(lefts[block.day] + width * block.lane.lane, minuteHeight(block.start))
                        .size(width, minuteHeight(block.shown))
                        .alpha(if (dragged) FADED else 1f),
                    actions,
                )
            }
        }
        drag.target?.let { Preview(model, it, lefts, widths) }
    }
}

private fun DrawScope.drawGrid(
    colors: ColorScheme,
    lefts: List<Float>,
    today: Int,
) {
    val hour = HOUR.dp.toPx()
    if (today >= 0) {
        drawRect(colors.surfaceContainerLow, Offset(lefts[today], 0f), Size(lefts[today + 1] - lefts[today], size.height))
    }
    repeat((size.height / hour).roundToInt()) {
        drawLine(colors.outline, Offset(0f, it * hour), Offset(size.width, it * hour), alpha = FADED)
        drawLine(colors.surfaceVariant, Offset(0f, it * hour + hour / 2), Offset(size.width, it * hour + hour / 2))
    }
    lefts.forEach { drawLine(colors.outline, Offset(it, 0f), Offset(it, size.height), alpha = FADED) }
}

/** Where the dragged block would land, with its times. */
@Composable
private fun Preview(
    model: WeekModel,
    target: DragTarget,
    lefts: List<Dp>,
    widths: List<Dp>,
) {
    val colors = MaterialTheme.colorScheme
    val start = target.start ?: return
    Box(
        Modifier
            .offset(lefts[target.day], minuteHeight(start))
            .size(widths[target.day], minuteHeight(maxOf(target.minutes, CalendarGrid.SNAP)))
            .background(colors.secondaryContainer.copy(alpha = PREVIEW_ALPHA), RoundedCornerShape(4.dp))
            .border(2.dp, colors.primary, RoundedCornerShape(4.dp)),
    ) {
        Text(
            Format.timeRange(model.timeAt(start), target.minutes.takeIf { it > 0 }).orEmpty(),
            Modifier.padding(horizontal = 3.dp),
            color = colors.onSurface,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private fun minuteHeight(minutes: Int): Dp = (HOUR.toFloat() * minutes / WeekModel.MINUTES_PER_HOUR).dp

@Composable
private fun BlockBox(
    model: WeekModel,
    block: Block,
    modifier: Modifier,
    actions: WeekActions,
) {
    val tick = actions.tick
    val colors = MaterialTheme.colorScheme
    val done = block.line.status == OccurrenceStatus.DONE
    val faded = done || block.line.status == OccurrenceStatus.SKIPPED
    val time = Format.timeRange(model.timeAt(block.start), block.minutes.takeIf { it > 0 }).orEmpty()
    val state =
        if (done) {
            ", done"
        } else if (faded) {
            ", skipped"
        } else {
            ""
        }
    Box(
        modifier
            .clickable(onClickLabel = "Open details") { actions.openItem(block.id, block.date) }
            .testTag(CalendarTags.block(block.id, block.date))
            .semantics { contentDescription = "${block.line.item.title}, $time$state" },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(1.dp)
                .background(if (faded) colors.surfaceVariant else colors.primaryContainer, RoundedCornerShape(4.dp)),
        )
        // beside a tick box the words are centred on it
        val words =
            if (tick == null) {
                Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
            } else {
                Modifier.padding(start = TAP.dp, end = 4.dp).heightIn(min = TAP.dp)
            }
        BlockWords(block, time, words)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 3.dp)
                .size(24.dp, 3.dp)
                .background(colors.outline, RoundedCornerShape(2.dp)),
        )
        tick?.let { TickBox(block.line, it, Modifier.align(Alignment.TopStart)) }
    }
}

/** The title of a block and, when it is long enough, its times. */
@Composable
private fun BlockWords(
    block: Block,
    time: String,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val done = block.line.status == OccurrenceStatus.DONE
    val faded = done || block.line.status == OccurrenceStatus.SKIPPED
    val color = if (faded) colors.onSurfaceVariant else colors.onPrimaryContainer
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Text(
            block.line.item.title,
            maxLines = if (block.shown >= TWO_LINES) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            textDecoration = if (done) TextDecoration.LineThrough else null,
            color = color,
            style = MaterialTheme.typography.labelMedium,
        )
        if (block.shown >= TALL) {
            Text(
                time,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                color = color,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
