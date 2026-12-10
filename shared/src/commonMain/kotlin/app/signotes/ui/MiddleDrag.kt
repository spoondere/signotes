package app.signotes.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import app.signotes.platform.isMiddlePress

/**
 * Middle mouse button drag pans a scrolling list or pane (desktop). Runs in the Initial pass, so rows
 * underneath never see the press; every other button and touch pass straight through.
 */
fun Modifier.middleDragScroll(vertical: ScrollableState?, horizontal: ScrollableState? = null): Modifier =
    pointerInput(vertical, horizontal) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type != PointerType.Mouse || !isMiddlePress(currentEvent)) return@awaitEachGesture
            down.consume()
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                if (!ch.pressed) { ch.consume(); break }
                val d = ch.position - ch.previousPosition
                vertical?.dispatchRawDelta(-d.y)
                horizontal?.dispatchRawDelta(-d.x)
                ch.consume()
            }
        }
    }
