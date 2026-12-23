package com.kyle.planner.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kyle.planner.ui.model.Reorder

private const val DRAG_ELEVATION = 12f

/** How close to the edge of the screen a dragged row starts the list scrolling, and how far it scrolls per frame. */
private const val SCROLL_EDGE = 72
private const val SCROLL_STEP = 10

/** Lets a drag scroll the list it is in: [state] scrolls it, [viewport] is its visible top and bottom in the window. */
class DragScroll(
    val state: ScrollState,
    val viewport: () -> ClosedFloatingPointRange<Float>,
)

/** The drag in progress, if any, and where the rows are. */
private class RowDrag {
    var index by mutableStateOf<Int?>(null)

    /** How far the finger has moved since the long press. */
    var moved by mutableFloatStateOf(0f)

    /** Window position of the dragged row when the drag began, and now (they differ once the list has scrolled). */
    var startTop by mutableFloatStateOf(0f)
    var top by mutableFloatStateOf(0f)

    /** Where in the row the finger is. */
    var grab = 0f

    val heights = mutableStateMapOf<Any, Int>()
    val tops = HashMap<Any, Float>()

    /** How far the dragged row is drawn from its place in the list, so that it stays under the finger. */
    val offset: Float get() = moved + startTop - top

    fun start(
        row: Int,
        key: Any,
        grabbedAt: Float,
    ) {
        moved = 0f
        grab = grabbedAt
        startTop = tops[key] ?: 0f
        top = startTop
        index = row
    }

    fun end() {
        index = null
        moved = 0f
    }

    fun <T> target(
        from: Int,
        rows: List<T>,
        keyOf: (T) -> Any,
    ): Int {
        val byIndex = rows.indices.mapNotNull { i -> heights[keyOf(rows[i])]?.let { i to it } }.toMap()
        return Reorder.target(from, offset, byIndex, rows.size)
    }
}

/**
 * A column of [rows] that can be reordered: [content] gets a `handle` modifier for the drag icon (long press, then drag;
 * also "Move up" / "Move down" accessibility actions). [onMove] is called with (from, to) indexes on drop. With
 * [scroll], dragging to the top or bottom edge scrolls the list.
 */
@Composable
fun <T> ReorderableColumn(
    rows: List<T>,
    keyOf: (T) -> Any,
    onMove: (Int, Int) -> Unit,
    scroll: DragScroll? = null,
    content: @Composable (T, Modifier) -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    val current by rememberUpdatedState(rows)
    val drag = remember { RowDrag() }
    val from = drag.index
    val target = from?.let { drag.target(it, rows, keyOf) }
    if (scroll != null) ScrollWhileDragging(drag, scroll)
    Column(Modifier.zIndex(if (from != null) 1f else 0f)) {
        rows.forEachIndexed { index, row ->
            val id = keyOf(row)
            key(id) {
                val handle =
                    Modifier
                        .pointerInput(index, rows.size, id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { drag.start(index, id, it.y) },
                                onDragEnd = {
                                    val to = drag.target(index, current, keyOf)
                                    drag.end()
                                    if (to != index) move(index, to)
                                },
                                onDragCancel = { drag.end() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    drag.moved += amount.y
                                },
                            )
                        }.semantics { customActions = moveActions(index, rows.size) { a, b -> move(a, b) } }
                Box(
                    Modifier
                        .onGloballyPositioned {
                            val y = it.positionInWindow().y
                            drag.tops[id] = y
                            if (drag.index == index) drag.top = y
                        }.onSizeChanged { drag.heights[id] = it.height }
                        .zIndex(if (from == index) 1f else 0f)
                        .graphicsLayer {
                            val dragged = drag.index
                            translationY =
                                when (dragged) {
                                    null -> 0f
                                    index -> drag.offset
                                    else ->
                                        Reorder
                                            .shift(index, dragged, target ?: dragged, drag.heights[keyOf(current[dragged])] ?: 0)
                                            .toFloat()
                                }
                            shadowElevation = if (dragged == index) DRAG_ELEVATION else 0f
                        },
                ) {
                    content(row, handle)
                }
            }
        }
    }
}

/** Scrolls while the dragged row is held near the edge it is being dragged towards. */
@Composable
private fun ScrollWhileDragging(
    drag: RowDrag,
    scroll: DragScroll,
) {
    val edge = with(LocalDensity.current) { SCROLL_EDGE.dp.toPx() }
    val step = with(LocalDensity.current) { SCROLL_STEP.dp.toPx() }
    val direction by remember(scroll.state) {
        derivedStateOf {
            val finger = drag.startTop + drag.grab + drag.moved
            val visible = scroll.viewport()
            when {
                drag.index == null -> 0
                drag.moved < 0f && finger < visible.start + edge -> -1
                drag.moved > 0f && finger > visible.endInclusive - edge -> 1
                else -> 0
            }
        }
    }
    LaunchedEffect(direction) {
        if (direction != 0) {
            do {
                withFrameNanos { }
            } while (scroll.state.scrollBy(direction * step) != 0f)
        }
    }
}

private fun moveActions(
    index: Int,
    size: Int,
    move: (Int, Int) -> Unit,
): List<CustomAccessibilityAction> =
    listOfNotNull(
        if (index > 0) {
            CustomAccessibilityAction("Move up") {
                move(index, index - 1)
                true
            }
        } else {
            null
        },
        if (index < size - 1) {
            CustomAccessibilityAction("Move down") {
                move(index, index + 1)
                true
            }
        } else {
            null
        },
    )
