package com.kyle.planner.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import com.kyle.planner.ui.model.Reorder

private const val DRAG_ELEVATION = 12f

/**
 * A column of [rows] that can be reordered: [content] gets a `handle` modifier for the drag icon (long press, then drag;
 * also "Move up" / "Move down" accessibility actions). [onMove] is called with (from, to) indexes on drop.
 */
@Composable
fun <T> ReorderableColumn(
    rows: List<T>,
    keyOf: (T) -> Any,
    onMove: (Int, Int) -> Unit,
    content: @Composable (T, Modifier) -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    var dragging by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    val from = dragging
    val target = from?.let { Reorder.target(it, offset, heights, rows.size) }
    Column {
        rows.forEachIndexed { index, row ->
            key(keyOf(row)) {
                val handle =
                    Modifier
                        .pointerInput(index, rows.size) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    dragging = index
                                    offset = 0f
                                },
                                onDragEnd = {
                                    val to = Reorder.target(index, offset, heights, rows.size)
                                    dragging = null
                                    offset = 0f
                                    if (to != index) move(index, to)
                                },
                                onDragCancel = {
                                    dragging = null
                                    offset = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                },
                            )
                        }.semantics { customActions = moveActions(index, rows.size) { a, b -> move(a, b) } }
                val dy =
                    when {
                        from == null -> 0f
                        from == index -> offset
                        else -> Reorder.shift(index, from, target ?: from, heights[from] ?: 0).toFloat()
                    }
                Box(
                    Modifier
                        .onSizeChanged { heights[index] = it.height }
                        .zIndex(if (from == index) 1f else 0f)
                        .graphicsLayer {
                            translationY = dy
                            shadowElevation = if (dragging == index) DRAG_ELEVATION else 0f
                        },
                ) {
                    content(row, handle)
                }
            }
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
