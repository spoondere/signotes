package app.signotes.export

import androidx.compose.ui.graphics.ImageBitmap
import app.signotes.data.FolderEntity
import app.signotes.data.GroupEntity
import app.signotes.data.InkCodec
import app.signotes.data.LinkEntity
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.data.Repository
import app.signotes.ink.InkLine
import app.signotes.ink.PageInkText
import app.signotes.model.PAGE_W
import app.signotes.model.PageObjects
import app.signotes.model.Paper
import app.signotes.model.Stroke
import app.signotes.model.TextBox
import app.signotes.model.segments
import app.signotes.model.baseStyle
import app.signotes.model.charStyles
import app.signotes.model.CharStyle
import app.signotes.model.Tool
import app.signotes.model.dotDate
import app.signotes.model.dotDateTime
import app.signotes.model.suggestCode
import app.signotes.platform.Platform
import app.signotes.resources.Res
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class ExportFormat(val label: String, val ext: String, val mime: String) {
    Pdf("PDF", "pdf", "application/pdf"),
    Png("PNG image", "png", "image/png"),
    Markdown("Markdown", "md", "text/markdown"),
    Signotes("Signotes file", "signotes", "application/zip"),
}

/** One page, loaded and ready to export. */
class ExportItem(
    val page: PageEntity,
    val pid: String,
    val notebook: NotebookEntity?,
    val strokes: List<Stroke>,
    val objects: PageObjects,
    /** Band bytes and objects.json, decrypted, for the Signotes format. */
    val bands: List<Pair<Int, ByteArray>>,
    val objectsJson: ByteArray?,
    /** Recognised handwriting, if this page has been recognised (milestone 7). */
    val inkLines: List<InkLine> = emptyList(),
)

/** Contents of a .signotes file's library.json. */
@Serializable
class LibraryFile(
    val folders: List<FolderEntity> = emptyList(),
    val notebooks: List<NotebookEntity> = emptyList(),
    val groups: List<GroupEntity> = emptyList(),
    val links: List<LinkEntity> = emptyList(),
)

@Serializable
class SignotesMeta(
    val format: String = "signotes", val version: Int = 1, val exportedAt: Long = 0, val scope: String = "", val pages: Int = 0,
    /** The constellation it came from (code and id); empty in files from before constellations. */
    val constellation: String = "", val constellationId: String = "",
)

class ImportResult(val added: Int, val updated: Int, val skipped: Int, val notebooks: Int, val renamedCodes: List<String>, val error: String? = null)

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

/**
 * Builds exports (PDF, Markdown, Signotes file) and reads Signotes files back in.
 * PNG needs Compose's text drawing, so it lives in the UI layer (ui/ExportRender.kt).
 */
class Exporter(
    private val repo: Repository,
    /** The constellation's code: page IDs leaving the app carry it, e.g. WORK·CW-2612050003. */
    private val code: String = "",
    private val constellationId: String = "",
) {

    // ------------------------------------------------------------------ loading

    /** Loads pages for export. Pages that can't be read (locked private) are left out. */
    suspend fun load(pages: List<PageEntity>, ids: Map<String, String>, notebooks: List<NotebookEntity>): List<ExportItem> {
        val nb = notebooks.associateBy { it.id }
        return pages.mapNotNull { p ->
            try {
                val bands = repo.plainChunks(p.id)
                val strokes = bands.flatMap { (_, b) -> try { InkCodec.decode(b) } catch (_: Exception) { emptyList() } }
                val objBytes = repo.plainObjects(p.id)
                val objects = objBytes?.let {
                    try { json.decodeFromString(PageObjects.serializer(), it.decodeToString()) } catch (_: Exception) { null }
                } ?: PageObjects()
                val ink = repo.readInkText(p.id)?.let {
                    try { json.decodeFromString(PageInkText.serializer(), it.decodeToString()).lines } catch (_: Exception) { null }
                } ?: emptyList()
                ExportItem(p, prefixed(code, ids[p.id] ?: ""), p.notebookId?.let { nb[it] }, strokes, objects, bands, objBytes, ink)
            } catch (_: Repository.LockedException) {
                null
            }
        }.sortedBy { it.pid }
    }

    // ------------------------------------------------------------------ fonts

    private val ttCache = HashMap<String, TrueType?>()

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun tt(file: String): TrueType? = ttCache.getOrPut(file) {
        try { TrueType(Res.readBytes("font/$file.ttf"), file.replace('_', '-')) } catch (_: Exception) { null }
    }

    /** The font file for a face, plus whether bold or italic must be faked. */
    private fun faceFile(face: String, bold: Boolean, italic: Boolean): Triple<String, Boolean, Boolean> {
        val style = when { bold && italic -> "bolditalic"; bold -> "bold"; italic -> "italic"; else -> "regular" }
        return when (face) {
            "sans" -> Triple("geist_$style", false, false)
            "serif" -> Triple("geistserif_regular", bold, italic)
            "pixel" -> Triple("geistpixel_square", bold, italic)
            else -> Triple("geistmono_$style", false, false)
        }
    }

    private class Face(val font: PdfFont, val fakeBold: Boolean, val skew: Float)

    private suspend fun face(doc: PdfDoc, face: String, bold: Boolean, italic: Boolean): Face? {
        val (file, fb, fi) = faceFile(face, bold, italic)
        val t = tt(file) ?: tt("geistmono_regular") ?: return null
        return Face(doc.font(file, t), fb, if (fi) 0.2f else 0f)
    }

    // ------------------------------------------------------------------ text layout

    /** Greedy word wrap, the way Compose wraps text boxes: words, then characters for long words. */
    private fun wrap(font: PdfFont, size: Float, text: String, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (para in text.split('\n')) {
            var line = ""
            for (word in para.split(' ')) {
                val cand = if (line.isEmpty()) word else "$line $word"
                if (font.measure(cand, size) <= maxW || line.isEmpty() && font.measure(word, size) <= maxW) { line = cand; continue }
                if (line.isNotEmpty()) { out += line; line = "" }
                // Break a word that is wider than the box.
                var w = word
                while (font.measure(w, size) > maxW && w.length > 1) {
                    var n = w.length - 1
                    while (n > 1 && font.measure(w.substring(0, n), size) > maxW) n--
                    out += w.substring(0, n)
                    w = w.substring(n)
                }
                line = w
            }
            out += line
        }
        return out
    }

    private fun lineHeight(f: PdfFont, size: Float) = (f.ascent - f.descent) / 1000f * size

    /** A piece of one line in one style. */
    private class Piece(val text: String, val face: Face, val style: CharStyle)
    private class RLine(val pieces: List<Piece>, val top: Float, val height: Float, val ascent: Float)
    private class LaidText(val box: TextBox, val lines: List<RLine>) {
        val height: Float get() = lines.lastOrNull()?.let { it.top + it.height } ?: 0f
    }

    /**
     * Lays out a text box with its styled ranges: greedy word wrap like Compose, each line as tall as
     * its biggest text. A word wider than the box runs over rather than breaking.
     */
    private suspend fun layoutTexts(doc: PdfDoc, texts: List<TextBox>): List<LaidText> {
        val faces = HashMap<String, Face?>()
        suspend fun faceOf(st: CharStyle): Face? = faces.getOrPut("${st.font}/${st.bold}/${st.italic}") { face(doc, st.font, st.bold, st.italic) }
        val out = ArrayList<LaidText>()
        for (t in texts) {
            if (t.text.isBlank()) continue
            val styles = t.charStyles()
            val maxW = t.w.coerceAtLeast(1f)
            val lines = ArrayList<RLine>()
            var y = 0f
            // Pieces of [from, to) split where the style changes.
            suspend fun pieces(from: Int, to: Int): List<Piece> {
                val ps = ArrayList<Piece>()
                var a = from
                while (a < to) {
                    var z = a + 1
                    while (z < to && styles[z] == styles[a]) z++
                    val f = faceOf(styles[a]) ?: return emptyList()
                    ps += Piece(t.text.substring(a, z), f, styles[a])
                    a = z
                }
                return ps
            }
            fun width(ps: List<Piece>) = ps.sumOf { it.face.font.measure(it.text, it.style.size).toDouble() }.toFloat()
            suspend fun emit(from: Int, to: Int) {
                val ps = pieces(from, to)
                val st = styles.getOrNull(from) ?: t.baseStyle
                val f0 = faceOf(st)
                val h = ps.maxOfOrNull { lineHeight(it.face.font, it.style.size) } ?: f0?.let { lineHeight(it.font, st.size) } ?: st.size * 1.2f
                val asc = ps.maxOfOrNull { it.face.font.ascent / 1000f * it.style.size } ?: f0?.let { it.font.ascent / 1000f * st.size } ?: st.size
                lines += RLine(ps, y, h, asc)
                y += h
            }
            var paraStart = 0
            while (paraStart <= t.text.length) {
                val nl = t.text.indexOf('\n', paraStart).let { if (it < 0) t.text.length else it }
                var lineStart = paraStart
                var lastBreak = -1 // index of the space after which the line can break
                var i = paraStart
                while (i < nl) {
                    if (t.text[i] == ' ') lastBreak = i
                    if (i > lineStart && width(pieces(lineStart, i + 1)) > maxW && lastBreak >= lineStart) {
                        emit(lineStart, lastBreak)
                        lineStart = lastBreak + 1
                        lastBreak = -1
                        i = lineStart
                        continue
                    }
                    i++
                }
                emit(lineStart, nl)
                paraStart = nl + 1
            }
            out += LaidText(t, lines)
        }
        return out
    }

    // ------------------------------------------------------------------ PDF

    private val M = 28f
    private val S = (PDF_W - 2 * 28f) / PAGE_W
    private val MUTE = 0xFF8A8A8A.toInt()
    private val INK = 0xFF0A0A0A.toInt()

    /**
     * A PDF: vector ink, real (selectable, searchable) text in the Geist faces, images.
     * With [contents], a contents page with links comes first and the PDF gets bookmarks.
     */
    suspend fun pdf(title: String, items: List<ExportItem>, contents: Boolean, paper: Boolean, highlightOverlap: Boolean = true): ByteArray = withContext(Dispatchers.Default) {
        val doc = PdfDoc(title)
        val mono = face(doc, "mono", false, false) ?: error("Couldn't load the Geist fonts for the PDF.")
        val monoBold = face(doc, "mono", true, false) ?: mono

        // Contents pages first (filled in once page numbers are known).
        val sections = items.groupBy { it.notebook }.entries.sortedWith(compareBy({ it.key == null }, { it.key?.code ?: "" }))
        val rowH = 16f
        val contentRows = if (contents) sections.sumOf { it.value.size + 2 } else 0
        val firstRows = ((PDF_H - 2 * M - 60f) / rowH).toInt()
        val moreRows = ((PDF_H - 2 * M) / rowH).toInt()
        val contentsPages = if (!contents) emptyList() else {
            val n = if (contentRows <= firstRows) 1 else 1 + (contentRows - firstRows + moreRows - 1) / moreRows
            List(n) { doc.newPage() }
        }

        val first = HashMap<String, Int>()
        for (item in items) first[item.page.id] = drawPage(doc, item, paper, mono, monoBold, highlightOverlap)

        if (contents) {
            var pi = 0
            var page = contentsPages[0]
            var y = M
            page.content.text(monoBold.font, 20f, M, y + 18f, title)
            page.content.text(mono.font, 9f, M, y + 36f, "${items.size} page${if (items.size == 1) "" else "s"} · exported ${dotDateTime(Platform.nowMillis())}")
            y += 60f
            fun row(): Float {
                if (y + rowH > PDF_H - M) { pi++; page = contentsPages[pi]; y = M }
                val r = y; y += rowH; return r
            }
            for ((nb, list) in sections) {
                val ry = row() + 6f
                val c = page.content
                if (nb != null) {
                    c.fillRgb(parseColour(nb.colour)); c.rect(M, ry + 2f, 9f, 9f); c.op("f")
                    c.fillRgb(INK)
                    c.text(monoBold.font, 11f, M + 16f, ry + 10f, "${nb.code}  ${nb.name}")
                } else {
                    c.fillRgb(INK)
                    c.text(monoBold.font, 11f, M + 16f, ry + 10f, "XX  Loose pages")
                }
                for (it in list) {
                    val yy = row()
                    val cc = page.content
                    cc.fillRgb(MUTE)
                    cc.text(mono.font, 8f, M + 16f, yy + 11f, it.pid)
                    cc.fillRgb(INK)
                    cc.text(mono.font, 9f, M + 130f, yy + 11f, clip(mono.font, 9f, it.page.title.ifBlank { "Untitled" }, PDF_W - 2 * M - 200f))
                    val d = dotDate(it.page.pageDate)
                    cc.fillRgb(MUTE)
                    cc.text(mono.font, 8f, PDF_W - M - mono.font.measure(d, 8f), yy + 11f, d)
                    first[it.page.id]?.let { target -> page.link(M, yy, PDF_W - 2 * M, rowH, target) }
                }
                row()
            }
        }

        val outline = if (!contents) emptyList() else sections.map { (nb, list) ->
            PdfOutline(
                nb?.let { "${it.code} ${it.name}" } ?: "Loose pages",
                first[list.first().page.id] ?: 0,
                list.map { PdfOutline("${it.pid} ${it.page.title.ifBlank { "Untitled" }}", first[it.page.id] ?: 0) },
            )
        }
        doc.build(outline)
    }

    private fun clip(f: PdfFont, size: Float, s: String, maxW: Float): String {
        if (f.measure(s, size) <= maxW) return s
        var n = s.length
        while (n > 0 && f.measure(s.substring(0, n) + "…", size) > maxW) n--
        return s.substring(0, n) + "…"
    }

    /** Draws one Signotes page across as many A4 sheets as it needs. Returns the first sheet's object id. */
    private suspend fun drawPage(doc: PdfDoc, item: ExportItem, paper: Boolean, mono: Face, monoBold: Face, highlightOverlap: Boolean): Int {
        val p = item.page
        val laid = layoutTexts(doc, item.objects.texts)
        var bottom = 400f
        for (s in item.strokes) bottom = max(bottom, s.maxY + s.width)
        for (t in laid) bottom = max(bottom, t.box.y + t.height)
        for (i in item.objects.images) bottom = max(bottom, i.y + i.h)
        bottom += 30f

        val headerH = 64f
        val firstUnits = (PDF_H - 2 * M - headerH - 14f) / S
        val moreUnits = (PDF_H - 2 * M - 14f) / S
        val sheets = if (bottom <= firstUnits) 1 else 1 + kotlin.math.ceil((bottom - firstUnits) / moreUnits).toInt()
        var unitTop = 0f
        var firstId = 0
        val paperKind = app.signotes.model.PaperSpec.parse(p.paper)
        for (sheet in 0 until sheets) {
            val pg = doc.newPage()
            if (sheet == 0) firstId = pg.id
            val c = pg.content
            var top = M
            if (sheet == 0) {
                c.fillRgb(INK)
                c.text(monoBold.font, 18f, M, M + 18f, clip(monoBold.font, 18f, p.title.ifBlank { "Untitled" }, PDF_W - 2 * M - 150f))
                if (p.subheading.isNotBlank()) { c.fillRgb(MUTE); c.text(mono.font, 10f, M, M + 34f, clip(mono.font, 10f, p.subheading, PDF_W - 2 * M - 150f)) }
                val code = item.notebook?.code ?: "XX"
                c.fillRgb(INK)
                c.text(monoBold.font, 18f, PDF_W - M - monoBold.font.measure(code, 18f), M + 18f, code)
                c.fillRgb(MUTE)
                c.text(mono.font, 8f, PDF_W - M - mono.font.measure(item.pid, 8f), M + 32f, item.pid)
                val d = dotDateTime(p.pageDate)
                c.text(mono.font, 8f, PDF_W - M - mono.font.measure(d, 8f), M + 44f, d)
                c.strokeRgb(INK); c.lineWidth(1f); c.moveTo(M, M + 54f); c.lineTo(PDF_W - M, M + 54f); c.op("S")
                top = M + headerH
            }
            val availPt = PDF_H - M - 14f - top
            val units = availPt / S
            // footer
            c.fillRgb(MUTE)
            val foot = "${item.pid}   ${sheet + 1}/$sheets"
            c.text(mono.font, 7f, PDF_W - M - mono.font.measure(foot, 7f), PDF_H - M + 4f, foot)

            c.save()
            c.rect(M, top, PDF_W - 2 * M, availPt); c.op("W n")
            c.cm(S, 0f, 0f, S, M, top - unitTop * S)
            val y0 = unitTop; val y1 = unitTop + units
            if (paper) drawPaper(c, paperKind, y0, y1)
            for (img in item.objects.images) if (img.y < y1 && img.y + img.h > y0) drawImage(doc, c, img.asset, img.x, img.y, img.w, img.h)
            val vis = item.strokes.filter { it.maxY + it.width >= y0 && it.minY - it.width <= y1 }
            drawHighlighters(doc, c, vis.filter { it.tool == Tool.Highlighter }, highlightOverlap)
            for (s in vis) if (s.tool != Tool.Highlighter) drawStroke(doc, c, s)
            for (t in laid) if (t.box.y < y1 && t.box.y + t.height > y0) drawText(c, t)
            // Recognised handwriting as invisible text over the ink, so the PDF can be searched and copied.
            for (line in item.inkLines) if (line.t < y1 && line.b > y0) {
                val size = ((line.b - line.t) * 0.8f).coerceIn(8f, 200f)
                val w = mono.font.measure(line.text, size)
                val scale = if (w > 0f) ((line.r - line.l) / w * 100f).coerceIn(10f, 1000f) else 100f
                c.invisibleText(mono.font, size, line.l, line.b - (line.b - line.t) * 0.2f, line.text, scale)
            }
            c.restore()
            unitTop += units
        }
        return firstId
    }

    private fun drawPaper(c: PdfContent, spec: app.signotes.model.PaperSpec, y0: Float, y1: Float) {
        val gap = spec.spacing
        val w = spec.weight
        when (spec.kind) {
            Paper.Dots -> {
                c.strokeRgb(0xFFC4C4C4.toInt()); c.lineWidth(w * 2f); c.op("1 J")
                var y = (y0 / gap).toInt() * gap
                while (y <= y1) {
                    var x = gap / 2
                    while (x < PAGE_W) { c.moveTo(x, y); c.lineTo(x, y); x += gap }
                    y += gap
                }
                c.op("S"); c.op("0 J")
            }
            Paper.Grid -> {
                c.strokeRgb(0xFFE2E2E2.toInt()); c.lineWidth(w)
                var y = (y0 / gap).toInt() * gap
                while (y <= y1) { c.moveTo(0f, y); c.lineTo(PAGE_W, y); y += gap }
                var x = 0f
                while (x <= PAGE_W) { c.moveTo(x, y0); c.lineTo(x, y1); x += gap }
                c.op("S")
            }
            Paper.Pixel -> {
                c.lineWidth(w)
                for (major in listOf(false, true)) {
                    c.strokeRgb(if (major) 0xFFD2D2D2.toInt() else 0xFFEBEBEB.toInt())
                    var i = (y0 / gap).toInt()
                    var y = i * gap
                    while (y <= y1) { if ((i % app.signotes.model.PIXEL_MAJOR == 0) == major) { c.moveTo(0f, y); c.lineTo(PAGE_W, y) }; y += gap; i++ }
                    var j = 0
                    var x = 0f
                    while (x <= PAGE_W) { if ((j % app.signotes.model.PIXEL_MAJOR == 0) == major) { c.moveTo(x, y0); c.lineTo(x, y1) }; x += gap; j++ }
                    c.op("S")
                }
            }
            Paper.Lines -> {
                c.strokeRgb(0xFFDADADA.toInt()); c.lineWidth(w)
                var y = (y0 / gap).toInt() * gap
                while (y <= y1) { c.moveTo(0f, y); c.lineTo(PAGE_W, y); y += gap }
                c.op("S")
                c.strokeRgb(0xFFFFC2AE.toInt()); c.lineWidth(1f); c.moveTo(70f, y0); c.lineTo(70f, y1); c.op("S")
            }
            Paper.Clear -> Unit
        }
    }

    /** Like the canvas: crossings build up, or each opacity is drawn solid in a group faded once. */
    private fun drawHighlighters(doc: PdfDoc, c: PdfContent, list: List<Stroke>, overlap: Boolean) {
        if (overlap) { for (s in list) drawStroke(doc, c, s); return }
        for ((a, group) in list.groupBy { it.inkAlpha }) {
            val inner = PdfContent()
            for (s in group) drawStroke(doc, inner, s, solid = true)
            val pad = group.maxOf { it.width }
            val name = doc.group(floatArrayOf(
                group.minOf { it.minX } - pad, group.minOf { it.minY } - pad,
                group.maxOf { it.maxX } + pad, group.maxOf { it.maxY } + pad,
            ), inner)
            c.save(); c.op("/${doc.alpha(a)} gs /$name Do"); c.restore()
        }
    }

    /** Pencil grain isn't reproduced in PDFs; pencil keeps a flat 82%. */
    private fun drawStroke(doc: PdfDoc, c: PdfContent, s: Stroke, solid: Boolean = false) {
        val pts = s.points
        if (pts.isEmpty()) return
        c.save()
        if (s.fill != null) {
            if (pts.size >= 3) {
                val fa = ((s.fill ushr 24) and 255) / 255f
                c.moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) c.lineTo(pts[i].x, pts[i].y)
                c.op("h")
                c.op("/${doc.alpha(fa)} gs"); c.fillRgb(s.fill); c.op("f")
                c.op("/${doc.alpha(1f)} gs")
                c.moveTo(pts[0].x, pts[0].y)
                for (i in 1 until pts.size) c.lineTo(pts[i].x, pts[i].y)
                c.op("h")
                c.strokeRgb(s.color); c.lineWidth(s.width); c.op("1 j"); c.op("S")
            }
            c.restore(); return
        }
        val a = if (solid) 1f else s.inkAlpha
        if (a < 1f) c.op("/${doc.alpha(a)} gs")
        if (pts.size == 1) {
            c.fillRgb(s.color); c.circle(pts[0].x, pts[0].y, s.width / 2f); c.op("f")
            c.restore(); return
        }
        val outline = s.pressure && (s.tool == Tool.Pen || s.tool == Tool.Pencil)
        if (outline) {
            val (poly, r0, r1) = outlinePolygon(s)
            c.fillRgb(s.color)
            c.moveTo(poly[0], poly[1])
            var i = 2
            while (i < poly.size) { c.lineTo(poly[i], poly[i + 1]); i += 2 }
            c.op("h f")
            // End caps filled separately, so overlapping winding can't punch holes.
            c.circle(pts[0].x, pts[0].y, r0); c.op("f")
            c.circle(pts.last().x, pts.last().y, r1); c.op("f")
        } else {
            c.strokeRgb(s.color); c.lineWidth(s.width)
            c.op(if (s.tool == Tool.Highlighter) "2 J" else "1 J"); c.op("1 j")
            // Same smoothing as the canvas: quadratic curves through midpoints, as cubics.
            var cx = pts[0].x; var cy = pts[0].y
            c.moveTo(cx, cy)
            for (i in 1 until pts.size - 1) {
                val qx = pts[i].x; val qy = pts[i].y
                val mx = (pts[i].x + pts[i + 1].x) / 2f; val my = (pts[i].y + pts[i + 1].y) / 2f
                c.curveTo(cx + 2f / 3f * (qx - cx), cy + 2f / 3f * (qy - cy), mx + 2f / 3f * (qx - mx), my + 2f / 3f * (qy - my), mx, my)
                cx = mx; cy = my
            }
            c.lineTo(pts.last().x, pts.last().y)
            c.op("S")
        }
        c.restore()
    }

    private fun drawText(c: PdfContent, t: LaidText) {
        val b = t.box
        c.save()
        for (line in t.lines) {
            val base = b.y + line.top + line.ascent
            var x = b.x
            for (pc in line.pieces) {
                val st = pc.style
                val f = pc.face.font
                val w = f.measure(pc.text, st.size)
                c.fillRgb(st.color)
                c.strokeRgb(st.color)
                if (pc.text.isNotEmpty()) c.text(f, st.size, x, base, pc.text, pc.face.fakeBold, pc.face.skew)
                if ((st.underline || st.strike) && pc.text.isNotBlank()) {
                    c.lineWidth(st.size * 0.06f)
                    if (st.underline) { c.moveTo(x, base + st.size * 0.12f); c.lineTo(x + w, base + st.size * 0.12f); c.op("S") }
                    if (st.strike) { c.moveTo(x, base - st.size * 0.28f); c.lineTo(x + w, base - st.size * 0.28f); c.op("S") }
                }
                x += w
            }
        }
        c.restore()
    }

    private suspend fun drawImage(doc: PdfDoc, c: PdfContent, asset: String, x: Float, y: Float, w: Float, h: Float) {
        val bytes = repo.readAsset(asset)
        val name = if (bytes == null) null else {
            val jpg = jpegInfo(bytes)
            if (jpg != null) doc.image(asset, jpg.first, jpg.second, bytes, jpg.third) { null }
            else {
                val bmp = decode(bytes)
                if (bmp == null) null else doc.image(asset, bmp.width, bmp.height, null, 3) { pixels(bmp) }
            }
        }
        if (name == null) {
            c.fillRgb(0xFFE6E6E6.toInt()); c.rect(x, y, w, h); c.op("f")
            return
        }
        c.save()
        c.cm(w, 0f, 0f, -h, x, y + h)
        c.op("/$name Do")
        c.restore()
    }

    // ------------------------------------------------------------------ Markdown

    /** One page as Markdown. Images point at assets/<name>; handwriting isn't text yet (milestone 7). */
    fun markdownPage(item: ExportItem, assetPrefix: String = "assets/"): String {
        val p = item.page
        val sb = StringBuilder()
        sb.append("# ").append(p.title.ifBlank { "Untitled" }).append("\n\n")
        if (p.subheading.isNotBlank()) sb.append("_").append(p.subheading).append("_\n\n")
        val meta = mutableListOf("`${item.pid}`", dotDateTime(p.pageDate), item.notebook?.name ?: "Loose page")
        val tags = try { Json.decodeFromString(ListSerializer(String.serializer()), p.tags) } catch (_: Exception) { emptyList() }
        if (tags.isNotEmpty()) meta += tags.joinToString(" ") { "#" + it.replace(' ', '-') }
        sb.append(meta.joinToString(" · ")).append("\n\n")
        // Text and images in reading order: top to bottom, then left to right.
        class Block(val y: Float, val x: Float, val md: String)
        val blocks = ArrayList<Block>()
        for (t in item.objects.texts) if (t.text.isNotBlank()) {
            // Each styled stretch gets its own markers, line by line (Markdown can't carry them across lines).
            val sb2 = StringBuilder()
            for (seg in t.segments()) {
                val parts = t.text.substring(seg.start, seg.end).split('\n')
                parts.forEachIndexed { i, part ->
                    if (i > 0) sb2.append("  \n")
                    var l = part
                    if (l.isNotBlank()) {
                        val lead = l.takeWhile { it == ' ' }
                        val trail = l.takeLastWhile { it == ' ' }
                        var core = l.trim()
                        if (seg.style.strike) core = "~~$core~~"
                        if (seg.style.italic) core = "_${core}_"
                        if (seg.style.bold) core = "**$core**"
                        l = lead + core + trail
                    }
                    sb2.append(l)
                }
            }
            blocks += Block(t.y, t.x, sb2.toString().trimEnd())
        }
        for (i in item.objects.images) blocks += Block(i.y, i.x, "![image]($assetPrefix${i.asset})")
        // Recognised handwriting, as paragraphs of consecutive lines.
        var para = StringBuilder(); var paraY = 0f; var paraX = 0f; var lastB = Float.NEGATIVE_INFINITY
        for (line in item.inkLines) {
            val gap = line.t - lastB
            if (para.isNotEmpty() && gap > (line.b - line.t) * 0.9f) { blocks += Block(paraY, paraX, para.toString()); para = StringBuilder() }
            if (para.isEmpty()) { paraY = line.t; paraX = line.l } else para.append(' ')
            para.append(line.text)
            lastB = line.b
        }
        if (para.isNotEmpty()) blocks += Block(paraY, paraX, para.toString())
        blocks.sortWith(compareBy({ (it.y / 40f).toInt() }, { it.x }))
        for (b in blocks) sb.append(b.md).append("\n\n")
        if (item.strokes.isNotEmpty() && item.inkLines.isEmpty()) sb.append("_This page's handwriting hasn't been recognised yet._\n")
        return sb.toString()
    }

    /** A single page with no images is a plain .md; anything else is a .zip with assets. */
    suspend fun markdown(items: List<ExportItem>, folderName: (NotebookEntity?) -> String, fileName: (ExportItem) -> String): Pair<ByteArray, Boolean> {
        if (items.size == 1 && items[0].objects.images.isEmpty()) return markdownPage(items[0]).encodeToByteArray() to false
        val zip = ZipWriter()
        val index = StringBuilder("# Signotes export\n\n")
        val assets = HashSet<String>()
        for ((nb, list) in items.groupBy { it.notebook }.entries.sortedWith(compareBy({ it.key == null }, { it.key?.code ?: "" }))) {
            val dir = folderName(nb)
            index.append("## ").append(nb?.let { "${it.code} ${it.name}" } ?: "Loose pages").append("\n\n")
            for (it in list) {
                val f = fileName(it) + ".md"
                zip.add("$dir/$f", markdownPage(it, "../assets/").encodeToByteArray())
                index.append("- [").append(it.pid).append(" ").append(it.page.title.ifBlank { "Untitled" }).append("](")
                    .append(urlPath("$dir/$f")).append(")\n")
                it.objects.images.forEach { im -> assets += im.asset }
            }
            index.append("\n")
        }
        for (a in assets) repo.readAsset(a)?.let { zip.add("assets/$a", it) }
        zip.add("index.md", index.toString().encodeToByteArray())
        return zip.finish() to true
    }

    private fun urlPath(s: String) = s.replace(" ", "%20")

    // ------------------------------------------------------------------ Signotes file

    /** A .signotes file (ZIP): library.json, each page's row, ink bands and objects, and assets. */
    suspend fun signotes(
        scope: String, items: List<ExportItem>, folders: List<FolderEntity>, notebooks: List<NotebookEntity>,
        groups: List<GroupEntity>, links: List<LinkEntity>,
    ): ByteArray = withContext(Dispatchers.Default) {
        val zip = ZipWriter()
        zip.add("signotes.json", meta(scope, items.size))
        addLibrary(zip, "", scope, items, folders, notebooks, groups, links)
        zip.finish()
    }

    /** signotes.json for a file from this constellation. */
    fun meta(scope: String, pages: Int): ByteArray = json.encodeToString(
        SignotesMeta.serializer(),
        SignotesMeta(exportedAt = Platform.nowMillis(), scope = scope, pages = pages, constellation = code, constellationId = constellationId),
    ).encodeToByteArray()

    /**
     * Writes library.json, pages and assets under [dir] ("" for the top, or "constellations/WORK/" for
     * one constellation's folder in a constellation or Everything file).
     */
    suspend fun addLibrary(
        zip: ZipWriter, dir: String, scope: String, items: List<ExportItem>, folders: List<FolderEntity>, notebooks: List<NotebookEntity>,
        groups: List<GroupEntity>, links: List<LinkEntity>,
    ) {
        val pageIds = items.map { it.page.id }.toSet()
        val nbIds = items.mapNotNull { it.page.notebookId }.toSet() + notebooks.filter { scope == "all" }.map { it.id }
        val nbs = notebooks.filter { it.id in nbIds }
        val folderIds = nbs.mapNotNull { it.folderId }.toSet() + items.mapNotNull { it.page.folderId }
        val lib = LibraryFile(
            folders = folders.filter { it.id in folderIds },
            notebooks = nbs,
            groups = groups.filter { it.notebookId in nbIds },
            links = links.filter { it.pageA in pageIds && it.pageB in pageIds },
        )
        zip.add("${dir}library.json", json.encodeToString(LibraryFile.serializer(), lib).encodeToByteArray())
        val assets = HashSet<String>()
        for (it in items) {
            val pd = "${dir}pages/${it.page.id}"
            zip.add("$pd/page.json", json.encodeToString(PageEntity.serializer(), it.page).encodeToByteArray())
            for ((idx, b) in it.bands) zip.add("$pd/chunk-${idx.toString().padStart(3, '0')}.ink", b)
            it.objectsJson?.let { o -> zip.add("$pd/objects.json", o) }
            it.objects.images.forEach { im -> assets += im.asset }
        }
        for (a in assets) repo.readAsset(a)?.let { zip.add("${dir}assets/$a", it) }
    }

    /** Reads a .signotes file; null if it isn't one. */
    fun readSignotes(bytes: ByteArray): Map<String, ByteArray>? {
        val files = ZipReader.read(bytes) ?: return null
        val meta = files["signotes.json"] ?: return null
        val ok = try { json.decodeFromString(SignotesMeta.serializer(), meta.decodeToString()).format == "signotes" } catch (_: Exception) { false }
        return if (ok) files else null
    }

    /**
     * A constellation or Everything file: constellations.json plus a folder per constellation
     * (constellations/<CODE>/…). Returns each entry with its files (paths relative to its folder),
     * or null for an ordinary file (one page, one notebook, or from before constellations).
     */
    fun constellationParts(files: Map<String, ByteArray>): List<Pair<app.signotes.data.Constellation, Map<String, ByteArray>>>? {
        val reg = files["constellations.json"]?.let { app.signotes.data.ConstellationStore.decode(it) } ?: return null
        val out = reg.filter { !it.deleted }.mapNotNull { c ->
            val pre = "constellations/${c.code}/"
            val sub = files.filterKeys { it.startsWith(pre) }.mapKeys { it.key.removePrefix(pre) }
            if (sub.isEmpty()) null else c to sub
        }
        return out.takeIf { it.isNotEmpty() }
    }

    /** Whether a Signotes file holds private pages or notebooks (so the key is needed to import). */
    fun hasPrivate(files: Map<String, ByteArray>): Boolean {
        val lib = files["library.json"]?.let { try { json.decodeFromString(LibraryFile.serializer(), it.decodeToString()) } catch (_: Exception) { null } }
        if (lib?.notebooks?.any { it.isPrivate } == true) return true
        return files.filterKeys { it.endsWith("/page.json") }.values.any { b ->
            try { json.decodeFromString(PageEntity.serializer(), b.decodeToString()).isPrivate } catch (_: Exception) { false }
        }
    }

    /**
     * Merges a Signotes file into the library: anything new is added; anything already here is
     * replaced only if the file's copy is newer. Notebook codes that clash get a new code.
     */
    suspend fun importSignotes(files: Map<String, ByteArray>, currentNotebooks: List<NotebookEntity>): ImportResult {
        val lib = files["library.json"]?.let { try { json.decodeFromString(LibraryFile.serializer(), it.decodeToString()) } catch (_: Exception) { null } }
            ?: return ImportResult(0, 0, 0, 0, emptyList(), "This file has no library.json.")
        for (f in lib.folders) {
            val ex = repo.folder(f.id)
            if (ex == null || f.updatedAt > ex.updatedAt) repo.importFolder(f)
        }
        val taken = currentNotebooks.associate { it.code to it.id }.toMutableMap()
        val renamed = ArrayList<String>()
        var nbCount = 0
        for (n in lib.notebooks) {
            val ex = repo.notebook(n.id)
            if (ex != null && n.updatedAt <= ex.updatedAt) continue
            var code = n.code
            val owner = taken[code]
            if (owner != null && owner != n.id) {
                code = suggestCode(n.name, taken.keys)
                renamed += "${n.code} → $code (${n.name})"
            }
            ex?.let { taken.remove(it.code) }
            taken[code] = n.id
            repo.importNotebook(n.copy(code = code))
            nbCount++
        }
        for (g in lib.groups) {
            val ex = repo.group(g.id)
            if (ex == null || g.updatedAt > ex.updatedAt) repo.importGroup(g)
        }
        var added = 0; var updated = 0; var skipped = 0
        val imported = ArrayList<PageEntity>()
        val pageFiles = files.keys.filter { it.startsWith("pages/") && it.endsWith("/page.json") }
        for (key in pageFiles) {
            val dir = key.removeSuffix("/page.json")
            val p = try { json.decodeFromString(PageEntity.serializer(), files.getValue(key).decodeToString()) } catch (_: Exception) { skipped++; continue }
            val ex = repo.page(p.id)
            if (ex != null && ex.updatedAt >= p.updatedAt) { skipped++; continue }
            val bands = files.filterKeys { it.startsWith("$dir/chunk-") && it.endsWith(".ink") }.mapNotNull { (k, v) ->
                k.substringAfterLast("chunk-").removeSuffix(".ink").toIntOrNull()?.let { it to v }
            }
            try {
                repo.importPage(p, bands, files["$dir/objects.json"])
                imported += p
                if (ex == null) added++ else updated++
            } catch (_: Repository.LockedException) {
                skipped++
            }
        }
        for (l in lib.links) repo.importLink(l)
        for ((k, v) in files) if (k.startsWith("assets/") && !k.endsWith("/")) repo.importAsset(k.removePrefix("assets/"), v)
        // Files hold images decrypted: a private page's images are encrypted again here (and plain
        // pages get plain names).
        for (p in imported) try { repo.convertPrivacy(p.id, repo.effectivelyPrivate(p)) } catch (_: Repository.LockedException) { }
        return ImportResult(added, updated, skipped, nbCount, renamed)
    }
}

/** "#RRGGBB" → ARGB; ink black if it can't be read. */
fun parseColour(hex: String): Int {
    val h = hex.removePrefix("#")
    return if (h.length == 6) (h.toLongOrNull(16)?.toInt() ?: 0x0A0A0A) or (0xFF shl 24) else 0xFF0A0A0A.toInt()
}

/** Decodes image bytes with Compose (all platforms); null if it isn't an image. */
fun decode(bytes: ByteArray): ImageBitmap? = try { bytes.decodeToImageBitmap() } catch (_: Exception) { null }

fun pixels(bmp: ImageBitmap): IntArray {
    val px = IntArray(bmp.width * bmp.height)
    bmp.readPixels(px, 0, 0, bmp.width, bmp.height)
    return px
}

/**
 * The pressure-width outline the canvas fills for pen and pencil: polygon points (x, y, x, y, …)
 * plus the radii of the round end caps.
 */
fun outlinePolygon(s: Stroke): Triple<FloatArray, Float, Float> {
    val p = s.points
    val n = p.size
    val hw = FloatArray(n) { i ->
        val pr = (p[max(i - 1, 0)].p + 2 * p[i].p + p[min(i + 1, n - 1)].p) / 4f
        s.width * (0.3f + 0.7f * pr) / 2f
    }
    val out = FloatArray(n * 4)
    for (i in 0 until n) {
        val a = p[max(i - 1, 0)]
        val b = p[min(i + 1, n - 1)]
        var dx = b.x - a.x
        var dy = b.y - a.y
        val len = sqrt(dx * dx + dy * dy)
        if (len > 0.0001f) { dx /= len; dy /= len } else { dx = 1f; dy = 0f }
        val nx = -dy * hw[i]; val ny = dx * hw[i]
        out[2 * i] = p[i].x + nx; out[2 * i + 1] = p[i].y + ny
        val j = 2 * n - 1 - i
        out[2 * j] = p[i].x - nx; out[2 * j + 1] = p[i].y - ny
    }
    return Triple(out, hw[0], hw[n - 1])
}

/** WORK·CW-2612050003: a page ID as it leaves the app, carrying its constellation's code. */
fun prefixed(code: String, id: String): String = if (code.isBlank() || id.isBlank()) id else "$code·$id"
