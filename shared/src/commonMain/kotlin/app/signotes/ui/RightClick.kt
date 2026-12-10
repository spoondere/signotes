package app.signotes.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import app.signotes.platform.isSecondaryPress

/**
 * A right-click that didn't drag: [onClick] gets the local position on release.
 *
 * Reads raw Press / Release events in the Initial pass instead of gesture detection, so it works
 * whatever other handlers on the same element do with the press. A right button counts if the
 * press reported it or the release does (on desktop the release carries the AWT button).
 */
fun Modifier.onRightClick(onClick: (Offset) -> Unit): Modifier = composed {
    val cb by rememberUpdatedState(onClick)
    pointerInput(Unit) {
        awaitPointerEventScope {
            var downAt: Offset? = null
            var right = false
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val ch = e.changes.firstOrNull() ?: continue
                if (ch.type != PointerType.Mouse) continue
                when (e.type) {
                    PointerEventType.Press -> {
                        downAt = ch.position
                        right = isSecondaryPress(e)
                    }
                    PointerEventType.Release -> {
                        val start = downAt
                        val isRight = right || isSecondaryPress(e)
                        downAt = null
                        right = false
                        if (isRight && (start == null || (ch.position - start).getDistance() < viewConfiguration.touchSlop)) cb(ch.position)
                    }
                    else -> Unit
                }
            }
        }
    }
}
