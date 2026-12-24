package com.kyle.planner.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates

/** A drag as seen by the calendar, in window positions (they stay put when the grid scrolls under the finger). */
internal interface DragListener {
    /** A drag began at [at]; false to leave the gesture alone. */
    fun start(at: Offset): Boolean

    fun move(at: Offset)

    fun drop()

    fun cancel()
}

/**
 * Drag as a calendar does it: a mouse drags at once, a finger after a long press, so that a swipe still scrolls.
 * [listener] is asked for each gesture; [coordinates] are those of the node this is on.
 */
internal fun Modifier.calendarDrag(
    key: Any,
    coordinates: () -> LayoutCoordinates?,
    listener: () -> DragListener,
): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)

            fun inWindow(local: Offset): Offset? = coordinates()?.takeIf { it.isAttached }?.localToWindow(local)
            val origin = inWindow(down.position) ?: return@awaitEachGesture
            val first =
                if (down.type == PointerType.Mouse) {
                    awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                } else {
                    awaitLongPressOrCancellation(down.id)
                } ?: return@awaitEachGesture
            val drag = listener()
            if (!drag.start(origin)) return@awaitEachGesture
            var dropped = false
            try {
                inWindow(first.position)?.let { drag.move(it) }
                do {
                    // the Initial pass is seen first, so neither a click nor a scroll below takes the drag over
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    // asked before consuming: when the system takes the gesture away, Compose sends an "up"
                    // that is consumed already, and that must not count as letting go
                    dropped = change?.changedToUp() == true
                    change?.consume()
                    change?.let { inWindow(it.position) }?.let { drag.move(it) }
                } while (change?.pressed == true)
            } finally {
                if (dropped) drag.drop() else drag.cancel()
            }
        }
    }
