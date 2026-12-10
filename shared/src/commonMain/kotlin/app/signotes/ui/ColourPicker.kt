package app.signotes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min

/**
 * The tile that opens the colour selector: a hue band, or the custom colour itself (with a hue
 * corner) when the current colour isn't one of the presets.
 */
@Composable
fun ColourPickerTile(custom: Color?, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(28.dp)
            .then(if (selected) Modifier.border(2.dp, Sg.ink).padding(3.dp) else Modifier)
            .border(Sg.border, Sg.ink)
            .clickable(onClick = onClick),
    ) {
        Canvas(Modifier.matchParentSize()) {
            if (custom != null) {
                drawRect(custom)
                drawRect(Brush.sweepGradient(HUES, Offset(size.width, size.height)), Offset(size.width * 0.55f, size.height * 0.55f), Size(size.width * 0.45f, size.height * 0.45f))
            } else {
                drawRect(Brush.sweepGradient(HUES, center))
            }
        }
    }
}

private val HUES = listOf(
    Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00), Color(0xFF00FFFF),
    Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
)

/**
 * Colour selector: a saturation/brightness square, a hue strip, and a hex field.
 * [initial] is the starting colour; [onPick] gets the chosen one as "#RRGGBB".
 */
@Composable
fun ColourPickerDialog(initial: Color, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val start = remember { rgbToHsv(initial) }
    var h by remember { mutableFloatStateOf(start[0]) }
    var s by remember { mutableFloatStateOf(start[1]) }
    var v by remember { mutableFloatStateOf(start[2]) }
    val colour = Color.hsv(h, s, v)
    var hex by remember { mutableStateOf(argbToHex(colour.toArgb())) }
    fun syncHex() { hex = argbToHex(Color.hsv(h, s, v).toArgb()) }

    SgDialog("Colour", onDismiss, width = 360.dp) {
        // Saturation (across) and brightness (down) for the current hue.
        Canvas(
            Modifier.fillMaxWidth().height(200.dp).border(Sg.border, Sg.ink)
                .pointerInput(Unit) {
                    fun at(p: Offset) {
                        s = (p.x / size.width).coerceIn(0f, 1f)
                        v = 1f - (p.y / size.height).coerceIn(0f, 1f)
                        syncHex()
                    }
                    detectTapGestures { at(it) }
                }
                .pointerInput(Unit) {
                    detectDragGestures { ch, _ ->
                        s = (ch.position.x / size.width).coerceIn(0f, 1f)
                        v = 1f - (ch.position.y / size.height).coerceIn(0f, 1f)
                        syncHex()
                    }
                },
        ) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(h, 1f, 1f))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
            val x = s * size.width
            val y = (1f - v) * size.height
            drawRect(Color.White, Offset(x - 7f, y - 7f), Size(14f, 14f), style = Stroke(3f))
            drawRect(Color.Black, Offset(x - 8f, y - 8f), Size(16f, 16f), style = Stroke(1.2f))
        }
        // Hue strip.
        Canvas(
            Modifier.fillMaxWidth().height(28.dp).border(Sg.border, Sg.ink)
                .pointerInput(Unit) { detectTapGestures { h = (it.x / size.width).coerceIn(0f, 1f) * 359.9f; syncHex() } }
                .pointerInput(Unit) { detectDragGestures { ch, _ -> h = (ch.position.x / size.width).coerceIn(0f, 1f) * 359.9f; syncHex() } },
        ) {
            drawRect(Brush.horizontalGradient(HUES))
            val x = h / 360f * size.width
            drawRect(Color.White, Offset(x - 3f, 0f), Size(6f, size.height), style = Stroke(3f))
            drawRect(Color.Black, Offset(x - 4f, 0f), Size(8f, size.height), style = Stroke(1.2f))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(36.dp).background(colour).border(Sg.border, Sg.ink))
            Field(hex, { t ->
                hex = t.take(7)
                parseHex(hex)?.let { c -> rgbToHsv(c).let { h = it[0]; s = it[1]; v = it[2] } }
            }, Modifier.width(120.dp), placeholder = "#RRGGBB", size = 13.sp)
            Spacer(Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            SqButton("Cancel", onDismiss)
            SqButton("Use colour", { onPick(argbToHex(Color.hsv(h, s, v).toArgb())); onDismiss() }, accent = true)
        }
    }
}

/** [hue 0–360, saturation 0–1, value 0–1]. */
private fun rgbToHsv(c: Color): FloatArray {
    val r = c.red; val g = c.green; val b = c.blue
    val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
    val d = mx - mn
    val hue = when {
        d == 0f -> 0f
        mx == r -> 60f * (((g - b) / d) % 6f)
        mx == g -> 60f * (((b - r) / d) + 2f)
        else -> 60f * (((r - g) / d) + 4f)
    }.let { if (it < 0f) it + 360f else it }.coerceIn(0f, 359.9f)
    return floatArrayOf(hue, if (mx == 0f) 0f else d / mx, mx)
}
