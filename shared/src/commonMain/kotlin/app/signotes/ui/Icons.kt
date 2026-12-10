package app.signotes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Draws [block] in a 24×24 coordinate box scaled to [size]. */
@Composable
private fun Ico(size: Dp, block: DrawScope.(u: Float) -> Unit) {
    Canvas(Modifier.size(size)) { block(this.size.width / 24f) }
}

private fun DrawScope.line(c: Color, u: Float, x1: Float, y1: Float, x2: Float, y2: Float, w: Float = 1.8f) =
    drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), w * u, StrokeCap.Square)

/** The Signotes mark: crossed curves with the orange dashed arc and square. */
@Composable
fun LogoMark(size: Dp, ink: Color = Sg.ink) {
    Canvas(Modifier.size(size * 1.36f, size)) {
        val u = this.size.height / 110f
        fun q(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float) = Path().apply {
            moveTo(x0 * u, y0 * u); quadraticTo(cx * u, cy * u, x1 * u, y1 * u)
        }
        val st = Stroke(width = 5f * u, cap = StrokeCap.Round)
        drawPath(q(50f, 4f, 54f, 52f, 4f, 56f), ink, style = st)
        drawPath(q(12f, 44f, 54f, 52f, 60f, 104f), ink, style = st)
        drawPath(q(44f, 100f, 50f, 60f, 100f, 54f), ink, style = st)
        drawPath(q(96f, 64f, 50f, 54f, 40f, 10f), ink, style = st)
        drawPath(
            q(48f, 58f, 66f, 20f, 124f, 22f), Sg.acc,
            style = Stroke(width = 4.5f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f * u, 5f * u))),
        )
        drawRect(Sg.acc, topLeft = Offset(126f * u, 12f * u), size = Size(20f * u, 20f * u))
    }
}

@Composable
fun IcoBack(tint: Color, size: Dp = 36.dp) = Ico(size) { u ->
    // An arrow in a square box.
    drawRect(tint, Offset(2f * u, 2f * u), Size(20f * u, 20f * u), style = Stroke(1.6f * u))
    line(tint, u, 7f, 12f, 17f, 12f, 1.6f)
    line(tint, u, 7f, 12f, 11f, 8f, 1.6f)
    line(tint, u, 7f, 12f, 11f, 16f, 1.6f)
}

@Composable
fun IcoPen(tint: Color, size: Dp = 26.dp) = Ico(size) { u ->
    val p = Path().apply {
        moveTo(16f * u, 4f * u); lineTo(20f * u, 8f * u); lineTo(8f * u, 20f * u); lineTo(4f * u, 20f * u); lineTo(4f * u, 16f * u); close()
    }
    drawPath(p, tint, style = Stroke(1.6f * u))
    line(tint, u, 14f, 6f, 18f, 10f, 1.4f)
}

@Composable
fun IcoHand(tint: Color, size: Dp = 26.dp) = Ico(size) { u ->
    val st = Stroke(1.6f * u, cap = StrokeCap.Round)
    for ((x, top) in listOf(7f to 9f, 10f to 5f, 13f to 4f, 16f to 6f)) {
        drawLine(tint, Offset(x * u, top * u), Offset(x * u, 13f * u), 1.6f * u, StrokeCap.Round)
    }
    val palm = Path().apply {
        moveTo(7f * u, 13f * u); lineTo(7f * u, 16f * u); quadraticTo(8f * u, 21f * u, 12f * u, 21f * u)
        quadraticTo(17f * u, 21f * u, 18f * u, 16f * u); lineTo(19f * u, 11f * u); lineTo(16f * u, 13f * u)
    }
    drawPath(palm, tint, style = st)
}

@Composable
fun IcoUndo(tint: Color, size: Dp = 22.dp) = Ico(size) { u ->
    val p = Path().apply { moveTo(5f * u, 10f * u); lineTo(15f * u, 10f * u); quadraticTo(20f * u, 10f * u, 20f * u, 15f * u); quadraticTo(20f * u, 20f * u, 15f * u, 20f * u); lineTo(10f * u, 20f * u) }
    drawPath(p, tint, style = Stroke(1.6f * u))
    line(tint, u, 5f, 10f, 9f, 6f, 1.6f)
    line(tint, u, 5f, 10f, 9f, 14f, 1.6f)
}

@Composable
fun IcoRedo(tint: Color, size: Dp = 22.dp) = Ico(size) { u ->
    val p = Path().apply { moveTo(19f * u, 10f * u); lineTo(9f * u, 10f * u); quadraticTo(4f * u, 10f * u, 4f * u, 15f * u); quadraticTo(4f * u, 20f * u, 9f * u, 20f * u); lineTo(14f * u, 20f * u) }
    drawPath(p, tint, style = Stroke(1.6f * u))
    line(tint, u, 19f, 10f, 15f, 6f, 1.6f)
    line(tint, u, 19f, 10f, 15f, 14f, 1.6f)
}

@Composable
fun IcoPlusBig(tint: Color, size: Dp) = Ico(size) { u ->
    drawRect(tint, Offset(9.5f * u, 1f * u), Size(5f * u, 22f * u))
    drawRect(tint, Offset(1f * u, 9.5f * u), Size(22f * u, 5f * u))
}

@Composable
fun IcoGridSquares(tint: Color, size: Dp) = Ico(size) { u ->
    for (r in 0 until 5) for (c in 0 until 4) drawRect(tint, Offset((1f + c * 6f) * u, (0.5f + r * 4.8f) * u), Size(3.2f * u, 3.2f * u))
}

/** Small node graph used on the Map card. */
@Composable
fun MapGlyph(modifier: Modifier) {
    Canvas(modifier) {
        val sx = size.width / 200f
        val sy = size.height / 160f
        fun o(x: Float, y: Float) = Offset(x * sx, y * sy)
        val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
        val edges = listOf((40f to 20f) to (51f to 105f), (51f to 105f) to (135f to 92f), (51f to 105f) to (135f to 150f), (135f to 92f) to (136f to 30f), (136f to 30f) to (182f to 70f), (182f to 70f) to (135f to 150f))
        for ((a, b) in edges) drawLine(Color(0xFF555555), o(a.first, a.second), o(b.first, b.second), 1f, pathEffect = dash)
        fun box(x: Float, y: Float, w: Float, fill: Color, border: Boolean) {
            drawRect(fill, o(x, y), Size(w * sx, w * sy))
            if (border) drawRect(Sg.ink, o(x, y), Size(w * sx, w * sy), style = Stroke(2f))
        }
        box(32f, 12f, 16f, Color.White, true)
        box(130f, 24f, 12f, Sg.ink, false)
        box(42f, 96f, 18f, Sg.ink, false)
        box(117f, 74f, 34f, Color(0xFFF15A24), true)
        box(174f, 62f, 16f, Color.White, true)
        box(127f, 142f, 16f, Sg.ink, false)
    }
}


@Composable
fun IcoLasso(tint: Color, size: Dp = 26.dp) = Ico(size) { u ->
    drawOval(tint, Offset(3f * u, 3f * u), Size(18f * u, 12f * u), style = Stroke(1.6f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * u, 2.5f * u))))
    val p = Path().apply { moveTo(8f * u, 14.5f * u); quadraticTo(6f * u, 19f * u, 10f * u, 21.5f * u) }
    drawPath(p, tint, style = Stroke(1.6f * u))
}

@Composable
fun IcoSelect(tint: Color, size: Dp = 26.dp) = Ico(size) { u ->
    val p = Path().apply {
        moveTo(5f * u, 3f * u); lineTo(19f * u, 13f * u); lineTo(12.5f * u, 14f * u); lineTo(16f * u, 21f * u)
        lineTo(13f * u, 22f * u); lineTo(9.5f * u, 15.5f * u); lineTo(5f * u, 20f * u); close()
    }
    drawPath(p, tint, style = Stroke(1.6f * u))
}

@Composable
fun IcoText(tint: Color, size: Dp = 26.dp) = Ico(size) { u ->
    drawRect(tint, Offset(4f * u, 4f * u), Size(16f * u, 2.6f * u))
    drawRect(tint, Offset(10.7f * u, 4f * u), Size(2.6f * u, 16f * u))
    drawRect(tint, Offset(8f * u, 19f * u), Size(8f * u, 1.6f * u))
}

/** Padlock at ([x], [y]) top-left, [s] tall. Closed and filled when [locked]; open outline when unlocked. */
fun DrawScope.lockGlyph(x: Float, y: Float, s: Float, tint: Color, locked: Boolean, alpha: Float = 1f) {
    val w = s * 0.8f
    val bodyTop = y + s * 0.42f
    val sw = s * 0.12f
    val shackleW = w * 0.62f
    val sx = x + (w - shackleW) / 2f
    val lift = if (locked) 0f else s * 0.14f
    val path = Path().apply {
        moveTo(sx, bodyTop - lift + (if (locked) 0f else s * 0.14f))
        lineTo(sx, y + shackleW / 2f - lift)
        arcTo(androidx.compose.ui.geometry.Rect(sx, y - lift, sx + shackleW, y + shackleW - lift), 180f, 180f, false)
        lineTo(sx + shackleW, bodyTop - (if (locked) 0f else lift + s * 0.1f))
    }
    drawPath(path, tint, alpha = alpha, style = Stroke(sw))
    if (locked) drawRect(tint, Offset(x, bodyTop), Size(w, s - (bodyTop - y)), alpha = alpha)
    else drawRect(tint, Offset(x + sw / 2f, bodyTop + sw / 2f), Size(w - sw, s - (bodyTop - y) - sw), alpha = alpha, style = Stroke(sw))
}

/** Lock mark for private pages and notebooks. */
@Composable
fun IcoLock(tint: Color, locked: Boolean, size: Dp = 14.dp) = Ico(size) { u ->
    lockGlyph(4f * u, 2f * u, 20f * u, tint, locked)
}

@Composable
fun IcoEraser(tint: Color, size: Dp = 26.dp) = Ico(size) { u ->
    // A block eraser on a slant, its rubber end shaded, over a baseline.
    val body = Path().apply {
        moveTo(13f * u, 4f * u); lineTo(20f * u, 11f * u); lineTo(11f * u, 20f * u); lineTo(4f * u, 13f * u); close()
    }
    drawPath(body, tint, style = Stroke(1.6f * u))
    val tip = Path().apply {
        moveTo(8.5f * u, 8.5f * u); lineTo(15.5f * u, 15.5f * u); lineTo(11f * u, 20f * u); lineTo(4f * u, 13f * u); close()
    }
    drawPath(tip, tint.copy(alpha = 0.35f))
    line(tint, u, 11f, 21f, 21f, 21f, 1.4f)
}
