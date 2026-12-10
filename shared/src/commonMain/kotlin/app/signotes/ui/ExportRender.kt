package app.signotes.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import app.signotes.export.ExportItem
import app.signotes.export.encodePng
import app.signotes.export.pixels
import app.signotes.model.PAGE_W
import app.signotes.model.Paper
import app.signotes.model.Tool
import app.signotes.model.dotDateTime
import kotlin.math.max
import kotlin.math.min

private const val HEADER = 110f
private const val MARGIN = 40f

/**
 * One page as a PNG: header (title, subheading, notebook code, page ID, date), then the whole page
 * at 1.6× (1600 px wide), drawn with the same code as the canvas. Very long pages are scaled down
 * to stay under 20,000 px tall.
 */
fun renderPagePng(
    item: ExportItem,
    paper: Boolean,
    tm: TextMeasurer,
    faces: Map<String, FontFamily>,
    images: Map<String, ImageBitmap?>,
    /** The text measurer's density (LocalDensity), so text comes out the same size as on the canvas. */
    density: Density,
    /** Highlighter crossings build up (true) or stay one tone (false). */
    highlightOverlap: Boolean = true,
): ByteArray {
    // Text sizes are page units; the measurer works in sp at [density], so convert like the canvas does.
    fun u(px: Float) = (px / density.density / density.fontScale).sp
    // Content height, measuring text the way the canvas lays it out.
    var bottom = 400f
    for (s in item.strokes) bottom = max(bottom, s.maxY + s.width)
    for (t in item.objects.texts) if (t.text.isNotBlank()) {
        val style = boxTextStyle(faces, t.font, t.bold, t.italic, t.underline, t.strike, Color(t.color), u(t.size))
        val h = tm.measure(richText(faces, t) { u(it) }, style, constraints = Constraints(maxWidth = t.w.toInt().coerceAtLeast(1))).size.height
        bottom = max(bottom, t.y + h)
    }
    for (i in item.objects.images) bottom = max(bottom, i.y + i.h)
    bottom += 30f

    val unitsW = PAGE_W + 2 * MARGIN
    val unitsH = HEADER + bottom + MARGIN
    val k = min(1.6f, 20_000f / unitsH)
    val w = (unitsW * k).toInt()
    val h = (unitsH * k).toInt()
    val bmp = ImageBitmap(w, h)
    val p = item.page
    val mono = faces["mono"] ?: FontFamily.Monospace
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bmp), Size(w.toFloat(), h.toFloat())) {
        drawRect(Color.White)
        withTransform({ scale(k, k, Offset.Zero) }) {
            // header
            val titleStyle = TextStyle(fontFamily = mono, fontWeight = FontWeight.Bold, fontSize = u(34f), color = Sg.Light.ink)
            val small = TextStyle(fontFamily = mono, fontSize = u(15f), color = Sg.Light.mute)
            drawText(tm.measure(p.title.ifBlank { "Untitled" }, titleStyle, maxLines = 1, constraints = Constraints(maxWidth = (PAGE_W - 260f).toInt())), topLeft = Offset(MARGIN, 26f))
            if (p.subheading.isNotBlank()) drawText(tm.measure(p.subheading, small, maxLines = 1, constraints = Constraints(maxWidth = (PAGE_W - 260f).toInt())), topLeft = Offset(MARGIN, 72f))
            val code = tm.measure(item.notebook?.code ?: "XX", titleStyle)
            drawText(code, topLeft = Offset(MARGIN + PAGE_W - code.size.width, 22f))
            val right = tm.measure("${item.pid}\n${dotDateTime(p.pageDate)}", small.copy(fontSize = u(13f), textAlign = androidx.compose.ui.text.style.TextAlign.End), constraints = Constraints.fixedWidth(300))
            drawText(right, topLeft = Offset(MARGIN + PAGE_W - 300f, 64f))
            drawLine(Sg.Light.ink, Offset(MARGIN, HEADER - 6f), Offset(MARGIN + PAGE_W, HEADER - 6f), 2f)
            // page
            withTransform({ translate(MARGIN, HEADER) }) {
                if (paper) drawPaper(app.signotes.model.PaperSpec.parse(p.paper), 0f, bottom)
                for (img in item.objects.images) drawImageRef(images[img.asset], img.x, img.y, img.w, img.h)
                drawHighlighters(item.strokes.filter { it.tool == Tool.Highlighter }, highlightOverlap, null)
                for (s in item.strokes) if (s.tool != Tool.Highlighter) drawInk(s, null)
                for (t in item.objects.texts) drawTextBox(tm, faces, t)
            }
            drawRect(Sg.Light.soft, Offset.Zero, Size(unitsW, unitsH), style = DrawStroke(1f))
        }
    }
    return encodePng(pixels(bmp), w, h)
}
