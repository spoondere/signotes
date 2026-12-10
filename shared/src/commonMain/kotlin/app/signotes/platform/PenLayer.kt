package app.signotes.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/**
 * Hardware pen layer (milestone 13): on Onyx Boox e-ink tablets the firmware draws the stroke
 * straight onto the panel while the pen moves (the Onyx pen SDK's raw drawing), far faster than
 * any app frame can. The app gets the finished stroke's points on pen-up, saves it like any
 * other, and its own drawing replaces the hardware preview.
 *
 * Elsewhere: not supported, and ink works as before.
 *
 * Coordinates are window pixels.
 */
expect object PenLayer {
    /** This device can have it (a Boox): Settings shows the switch. */
    val supported: Boolean

    /** Armed right now: pen strokes inside the area come through [onStroke], not as pointer events. */
    val active: Boolean

    /** What to draw with and where; null switches the layer off. Cheap to call with the same value. */
    fun configure(spec: PenLayerSpec?)

    /** A finished stroke (called on the main thread). */
    var onStroke: ((List<PenSample>) -> Unit)?

    /** When the layer last handed over a stroke (uptime ms; 0 = never). */
    val lastDeliveryAt: Long

    /** A pen stroke came through as ordinary input and the layer never delivered it: after two, it turns itself off. */
    fun missed()

    /** What the layer is doing, for Settings (several lines). */
    val status: String
}

/** One point of a hardware stroke: window pixels, pressure 0–1, ms since the stroke began. */
class PenSample(val x: Float, val y: Float, val pressure: Float, val t: Int)

/** A rectangle in window pixels. */
data class WinRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The hardware brush closest to each tool. */
enum class PenStyle { Pen, PenPressure, Pencil, Marker }

data class PenLayerSpec(
    /** The canvas, in window pixels. */
    val area: WinRect,
    /** Controls over the canvas (undo, zoom, tool panel) where the pen must stay a pointer. */
    val exclude: List<WinRect>,
    val argb: Int,
    /** Stroke width in screen pixels (page width × zoom). */
    val widthPx: Float,
    val style: PenStyle,
)

/** Things on screen that switch the pen layer off or keep it out of an area. */
object PenGuards {
    /** Open dialogs and menus: while any is open the layer is off, so the pen works them. */
    var blockers by mutableIntStateOf(0)

    /** Controls drawn over the canvas, by owner. */
    val excludes = mutableStateMapOf<Any, WinRect>()
}

/** Call inside a dialog's or menu's content: the pen layer pauses while it's open. */
@Composable
fun PenBlock() {
    DisposableEffect(Unit) {
        PenGuards.blockers++
        onDispose { PenGuards.blockers-- }
    }
}

/** Marks a control drawn over the canvas: the pen layer leaves it to the pointer. */
fun Modifier.penExclude(): Modifier = composed {
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { PenGuards.excludes.remove(key) } }
    onGloballyPositioned { c ->
        val p = c.positionInWindow()
        val r = WinRect(p.x.toInt(), p.y.toInt(), (p.x + c.size.width).toInt(), (p.y + c.size.height).toInt())
        if (PenGuards.excludes[key] != r) PenGuards.excludes[key] = r
    }
}
