package app.signotes.export

import kotlin.math.abs
import kotlin.math.roundToLong

/** A4 in PDF points. */
const val PDF_W = 595f
const val PDF_H = 842f

/** Number in PDF syntax: up to 3 decimals, no exponent. */
fun pdfNum(v: Float): String {
    if (v.isNaN() || v.isInfinite()) return "0"
    val r = (v * 1000f).roundToLong()
    val neg = r < 0
    val a = abs(r)
    val whole = a / 1000
    val frac = a % 1000
    val sb = StringBuilder()
    if (neg && a != 0L) sb.append('-')
    sb.append(whole)
    if (frac != 0L) {
        sb.append('.')
        var f = frac.toString().padStart(3, '0')
        f = f.trimEnd('0')
        sb.append(f)
    }
    return sb.toString()
}

private fun hex2(b: Int): String = "0123456789ABCDEF"[(b ushr 4) and 15].toString() + "0123456789ABCDEF"[b and 15]

/** PDF text string as UTF-16BE hex, for titles and bookmarks. */
fun pdfText(s: String): String {
    val sb = StringBuilder("<FEFF")
    for (ch in s) { sb.append(hex2(ch.code ushr 8)); sb.append(hex2(ch.code and 0xFF)) }
    return sb.append('>').toString()
}

/** Name-safe PostScript font name. */
private fun psName(s: String) = s.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "Font" }

/** An embedded TrueType font with a WinAnsi encoding. */
class PdfFont(val res: String, val tt: TrueType) {
    /** Bytes to show [s] (WinAnsi codes; characters the encoding lacks become '?'). */
    fun encode(s: String): IntArray = IntArray(s.length) { WinAnsi.code(s[it].code) }

    fun widthOf(code: Int): Int {
        val cp = WinAnsi.unicode(code)
        return if (cp < 0) 0 else tt.width(if (tt.hasChar(cp)) cp else '?'.code)
    }

    /** Width of [s] at [size] points. */
    fun measure(s: String, size: Float): Float = encode(s).sumOf { widthOf(it) } * size / 1000f

    val ascent: Float get() = tt.ascent * 1000f / tt.unitsPerEm
    val descent: Float get() = tt.descent * 1000f / tt.unitsPerEm
}

/** Content stream builder. Coordinates: see [PdfDoc.newPage]. */
class PdfContent {
    val b = Bytes(16 * 1024)

    fun op(s: String) { b.ascii(s); b.byte('\n'.code) }
    fun n(vararg v: Float): String = v.joinToString(" ") { pdfNum(it) }

    fun save() = op("q")
    fun restore() = op("Q")
    fun cm(a: Float, bb: Float, c: Float, d: Float, e: Float, f: Float) = op("${n(a, bb, c, d, e, f)} cm")
    fun fillRgb(argb: Int) = op("${n(((argb ushr 16) and 255) / 255f, ((argb ushr 8) and 255) / 255f, (argb and 255) / 255f)} rg")
    fun strokeRgb(argb: Int) = op("${n(((argb ushr 16) and 255) / 255f, ((argb ushr 8) and 255) / 255f, (argb and 255) / 255f)} RG")
    fun lineWidth(w: Float) = op("${n(w)} w")
    fun moveTo(x: Float, y: Float) = op("${n(x, y)} m")
    fun lineTo(x: Float, y: Float) = op("${n(x, y)} l")
    fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = op("${n(x1, y1, x2, y2, x3, y3)} c")
    fun rect(x: Float, y: Float, w: Float, h: Float) = op("${n(x, y, w, h)} re")

    /** Circle as four Bézier arcs. */
    fun circle(cx: Float, cy: Float, r: Float) {
        val k = 0.5523f * r
        moveTo(cx + r, cy)
        curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
        curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
        curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
        curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
        op("h")
    }

    /** Invisible text (render mode 3) on a baseline, stretched horizontally by [hScale] %: a search layer. */
    fun invisibleText(font: PdfFont, size: Float, x: Float, baseline: Float, s: String, hScale: Float) {
        op("BT")
        op("/${font.res} ${n(size)} Tf")
        op("3 Tr")
        op("${n(hScale)} Tz")
        op("${n(1f, 0f, 0f, -1f, x, baseline)} Tm")
        val sb = StringBuilder("<")
        for (c in font.encode(s)) sb.append(hex2(c))
        sb.append("> Tj")
        op(sb.toString())
        op("ET")
    }

    /**
     * One line of text with its top-left baseline at ([x], [y]) in a y-down space.
     * [fakeBold] strokes the outline; [skew] slants it (for faces without bold or italic files).
     */
    fun text(font: PdfFont, size: Float, x: Float, y: Float, s: String, fakeBold: Boolean = false, skew: Float = 0f) {
        op("BT")
        op("/${font.res} ${n(size)} Tf")
        if (fakeBold) { op("2 Tr"); op("${n(size * 0.03f)} w") } else op("0 Tr")
        op("100 Tz")
        op("${n(1f, 0f, skew, -1f, x, y)} Tm")
        val sb = StringBuilder("<")
        for (c in font.encode(s)) sb.append(hex2(c))
        sb.append("> Tj")
        op(sb.toString())
        op("ET")
    }
}

/** A page being built. */
class PdfPage internal constructor(val id: Int) {
    val content = PdfContent()
    internal val annots = ArrayList<String>()

    /** A clickable area that jumps to another page. Coordinates in the page's y-down space. */
    fun link(x: Float, y: Float, w: Float, h: Float, targetPageId: Int) {
        annots += "<< /Type /Annot /Subtype /Link /Border [0 0 0] /Rect [${pdfNum(x)} ${pdfNum(PDF_H - y - h)} ${pdfNum(x + w)} ${pdfNum(PDF_H - y)}] " +
            "/Dest [$targetPageId 0 R /XYZ null null null] >>"
    }
}

/** A bookmark in the PDF's outline. */
class PdfOutline(val title: String, val pageId: Int, val children: List<PdfOutline> = emptyList())

/**
 * Minimal PDF 1.7 writer: pages, embedded TrueType fonts, images, transparency,
 * page links and bookmarks. Each page's content starts with a flip, so drawing code
 * uses a y-down space with the origin at the top left, in points.
 */
class PdfDoc(private val title: String) {
    private val bodies = ArrayList<ByteArray?>()
    private val pages = ArrayList<PdfPage>()
    private val fonts = ArrayList<Pair<PdfFont, Int>>()
    private val fontByName = HashMap<String, PdfFont>()
    private val alphas = HashMap<String, String>()
    private val images = LinkedHashMap<String, Pair<String, Int>>()
    private val forms = ArrayList<Pair<String, Int>>()

    private val pagesId = reserve()
    private val resourcesId = reserve()

    fun reserve(): Int { bodies += null; return bodies.size }

    private fun put(id: Int, body: String) { bodies[id - 1] = body.encodeToByteArray() }

    private fun putStream(id: Int, dict: String, data: ByteArray, compress: Boolean = true) {
        val packed = if (compress) zlib(data) else data
        val b = Bytes(packed.size + 128)
        b.ascii("<< $dict /Length ${packed.size}${if (compress) " /Filter /FlateDecode" else ""} >>\nstream\n")
        b.bytes(packed)
        b.ascii("\nendstream")
        bodies[id - 1] = b.toByteArray()
    }

    /** Registers a font (once per [key]). */
    fun font(key: String, tt: TrueType): PdfFont = fontByName.getOrPut(key) {
        val f = PdfFont("F${fonts.size + 1}", tt)
        val fileId = reserve(); val descId = reserve(); val fontId = reserve()
        putStream(fileId, "/Length1 ${tt.data.size}", tt.data)
        val upm = tt.unitsPerEm
        fun s(v: Int) = v * 1000 / upm
        val name = psName(tt.name)
        put(descId, "<< /Type /FontDescriptor /FontName /$name /Flags 32 " +
            "/FontBBox [${s(tt.bbox[0])} ${s(tt.bbox[1])} ${s(tt.bbox[2])} ${s(tt.bbox[3])}] " +
            "/ItalicAngle ${tt.italicAngle} /Ascent ${s(tt.ascent)} /Descent ${s(tt.descent)} /CapHeight ${s(tt.capHeight)} /StemV 80 /FontFile2 $fileId 0 R >>")
        val widths = (32..255).joinToString(" ") { f.widthOf(it).toString() }
        put(fontId, "<< /Type /Font /Subtype /TrueType /BaseFont /$name /FirstChar 32 /LastChar 255 /Widths [$widths] " +
            "/Encoding /WinAnsiEncoding /FontDescriptor $descId 0 R >>")
        fonts += f to fontId
        f
    }

    /** Graphics state name for a fill/stroke opacity. */
    fun alpha(a: Float): String {
        val key = pdfNum(a)
        return alphas.getOrPut(key) {
            val id = reserve()
            put(id, "<< /Type /ExtGState /ca $key /CA $key >>")
            "GS${alphas.size + 1}:$id"
        }.substringBefore(':')
    }

    /**
     * Registers an image (once per [key]) and returns its resource name, or null if it can't be read.
     * JPEG files are embedded as they are; anything else as RGB pixels plus an alpha mask.
     */
    fun image(key: String, w: Int, h: Int, jpeg: ByteArray?, jpegComponents: Int, argb: () -> IntArray?): String? {
        images[key]?.let { return it.first }
        val id = reserve()
        if (jpeg != null) {
            val cs = when (jpegComponents) { 1 -> "/DeviceGray"; 4 -> "/DeviceCMYK /Decode [1 0 1 0 1 0 1 0]"; else -> "/DeviceRGB" }
            putStream(id, "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace $cs /BitsPerComponent 8 /Filter /DCTDecode", jpeg, compress = false)
        } else {
            val px = argb() ?: run { bodies[id - 1] = "null".encodeToByteArray(); return null }
            val rgb = ByteArray(w * h * 3)
            val a = ByteArray(w * h)
            var opaque = true
            for (i in 0 until w * h) {
                val c = px[i]
                rgb[i * 3] = (c ushr 16).toByte(); rgb[i * 3 + 1] = (c ushr 8).toByte(); rgb[i * 3 + 2] = c.toByte()
                a[i] = (c ushr 24).toByte()
                if ((c ushr 24) != 255) opaque = false
            }
            var smask = ""
            if (!opaque) {
                val mid = reserve()
                putStream(mid, "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceGray /BitsPerComponent 8", a)
                smask = " /SMask $mid 0 R"
            }
            putStream(id, "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /DeviceRGB /BitsPerComponent 8$smask", rgb)
        }
        val name = "Im${images.size + 1}"
        images[key] = name to id
        return name
    }

    /**
     * A form XObject that is its own transparency group: drawn with an opacity, it is faded as a whole,
     * so shapes inside it that overlap don't double up. [bbox] is left, top, right, bottom in the
     * coordinates current where it is drawn. Returns its resource name, for "/Name Do".
     */
    fun group(bbox: FloatArray, content: PdfContent): String {
        val id = reserve()
        putStream(
            id,
            "/Type /XObject /Subtype /Form /BBox [${bbox.joinToString(" ") { pdfNum(it) }}] " +
                "/Group << /S /Transparency /CS /DeviceRGB >> /Resources $resourcesId 0 R",
            content.b.toByteArray(),
        )
        val name = "Fm${forms.size + 1}"
        forms += name to id
        return name
    }

    /** A new A4 page; its content is already flipped to y-down. */
    fun newPage(): PdfPage {
        val p = PdfPage(reserve())
        p.content.cm(1f, 0f, 0f, -1f, 0f, PDF_H)
        pages += p
        return p
    }

    fun build(outline: List<PdfOutline> = emptyList()): ByteArray {
        // pages
        for (p in pages) {
            val cid = reserve()
            putStream(cid, "", p.content.b.toByteArray())
            val annots = if (p.annots.isEmpty()) "" else " /Annots [${p.annots.joinToString(" ")}]"
            put(p.id, "<< /Type /Page /Parent $pagesId 0 R /MediaBox [0 0 ${pdfNum(PDF_W)} ${pdfNum(PDF_H)}] " +
                "/Resources $resourcesId 0 R /Contents $cid 0 R$annots >>")
        }
        put(pagesId, "<< /Type /Pages /Kids [${pages.joinToString(" ") { "${it.id} 0 R" }}] /Count ${pages.size} >>")
        val fontRes = fonts.joinToString(" ") { "/${it.first.res} ${it.second} 0 R" }
        val gsRes = alphas.values.joinToString(" ") { v -> "/${v.substringBefore(':')} ${v.substringAfter(':')} 0 R" }
        val imRes = (images.values + forms).joinToString(" ") { "/${it.first} ${it.second} 0 R" }
        put(resourcesId, "<< /Font << $fontRes >> /ExtGState << $gsRes >> /XObject << $imRes >> >>")

        // outline
        var outlinesId = 0
        if (outline.isNotEmpty()) {
            outlinesId = reserve()
            fun writeLevel(items: List<PdfOutline>, parent: Int): Pair<Int, Int> {
                val ids = items.map { reserve() }
                items.forEachIndexed { i, o ->
                    val sb = StringBuilder("<< /Title ${pdfText(o.title)} /Parent $parent 0 R /Dest [${o.pageId} 0 R /XYZ null null null]")
                    if (i > 0) sb.append(" /Prev ${ids[i - 1]} 0 R")
                    if (i < ids.size - 1) sb.append(" /Next ${ids[i + 1]} 0 R")
                    if (o.children.isNotEmpty()) {
                        val (f, l) = writeLevel(o.children, ids[i])
                        sb.append(" /First $f 0 R /Last $l 0 R /Count -${o.children.size}")
                    }
                    sb.append(" >>")
                    put(ids[i], sb.toString())
                }
                return ids.first() to ids.last()
            }
            val (f, l) = writeLevel(outline, outlinesId)
            put(outlinesId, "<< /Type /Outlines /First $f 0 R /Last $l 0 R /Count ${outline.size} >>")
        }
        val infoId = reserve()
        put(infoId, "<< /Title ${pdfText(title)} /Producer ${pdfText("Signotes")} >>")
        val catalogId = reserve()
        put(catalogId, "<< /Type /Catalog /Pages $pagesId 0 R${if (outlinesId > 0) " /Outlines $outlinesId 0 R /PageMode /UseOutlines" else ""} >>")

        val out = Bytes(1 shl 16)
        out.ascii("%PDF-1.7\n%")
        out.bytes(byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte()))
        out.ascii("\n")
        val offsets = IntArray(bodies.size)
        bodies.forEachIndexed { i, body ->
            offsets[i] = out.size
            out.ascii("${i + 1} 0 obj\n")
            out.bytes(body ?: "null".encodeToByteArray())
            out.ascii("\nendobj\n")
        }
        val xref = out.size
        out.ascii("xref\n0 ${bodies.size + 1}\n0000000000 65535 f \n")
        for (o in offsets) out.ascii(o.toString().padStart(10, '0') + " 00000 n \n")
        out.ascii("trailer\n<< /Size ${bodies.size + 1} /Root $catalogId 0 R /Info $infoId 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}

/** Width/height and colour components of a JPEG, read from its SOF marker; null if not a JPEG. */
fun jpegInfo(b: ByteArray): Triple<Int, Int, Int>? {
    if (b.size < 4 || (b[0].toInt() and 0xFF) != 0xFF || (b[1].toInt() and 0xFF) != 0xD8) return null
    var i = 2
    while (i + 9 < b.size) {
        if ((b[i].toInt() and 0xFF) != 0xFF) { i++; continue }
        val m = b[i + 1].toInt() and 0xFF
        if (m == 0xD8 || m in 0xD0..0xD7 || m == 0x01 || m == 0xFF) { i += if (m == 0xFF) 1 else 2; continue }
        val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
        if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
            val h = ((b[i + 5].toInt() and 0xFF) shl 8) or (b[i + 6].toInt() and 0xFF)
            val w = ((b[i + 7].toInt() and 0xFF) shl 8) or (b[i + 8].toInt() and 0xFF)
            val comps = b[i + 9].toInt() and 0xFF
            return Triple(w, h, comps)
        }
        i += 2 + len
    }
    return null
}
