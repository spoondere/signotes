package app.signotes.export

/**
 * Just enough of a TrueType file to embed it in a PDF and lay out text with it:
 * units per em, vertical metrics, bounding box, the Unicode → glyph map and glyph advances.
 */
class TrueType(val data: ByteArray, val name: String) {
    private fun u8(i: Int) = data[i].toInt() and 0xFF
    private fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
    private fun s16(i: Int) = u16(i).toShort().toInt()
    private fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)

    private val tables = HashMap<String, Int>()

    val unitsPerEm: Int
    val ascent: Int
    val descent: Int
    val lineGap: Int
    val bbox: IntArray
    val italicAngle: Int
    val capHeight: Int
    private val advances: IntArray
    private val cmap = HashMap<Int, Int>()

    init {
        val n = u16(4)
        for (t in 0 until n) {
            val r = 12 + t * 16
            tables[data.decodeToString(r, r + 4)] = u32(r + 8)
        }
        val head = tables.getValue("head")
        unitsPerEm = u16(head + 18)
        bbox = intArrayOf(s16(head + 36), s16(head + 38), s16(head + 40), s16(head + 42))
        val hhea = tables.getValue("hhea")
        ascent = s16(hhea + 4)
        descent = s16(hhea + 6)
        lineGap = s16(hhea + 8)
        val numH = u16(hhea + 34)
        val numGlyphs = u16(tables.getValue("maxp") + 4)
        val hmtx = tables.getValue("hmtx")
        advances = IntArray(numGlyphs) { g -> u16(hmtx + 4 * minOf(g, numH - 1)) }
        italicAngle = tables["post"]?.let { s16(it + 4) } ?: 0
        capHeight = tables["OS/2"]?.let { os2 -> if (u16(os2) >= 2) s16(os2 + 88) else ascent } ?: ascent
        readCmap()
    }

    private fun readCmap() {
        val base = tables["cmap"] ?: return
        val count = u16(base + 2)
        var fmt4 = -1; var fmt12 = -1
        for (i in 0 until count) {
            val r = base + 4 + i * 8
            val pid = u16(r); val eid = u16(r + 2)
            val off = base + u32(r + 4)
            val fmt = u16(off)
            if (pid == 3 && eid == 10 && fmt == 12) fmt12 = off
            if ((pid == 3 && eid == 1 || pid == 0) && fmt == 4 && fmt4 < 0) fmt4 = off
            if (pid == 0 && fmt == 12 && fmt12 < 0) fmt12 = off
        }
        if (fmt12 >= 0) {
            val groups = u32(fmt12 + 12)
            for (g in 0 until groups) {
                val r = fmt12 + 16 + g * 12
                val start = u32(r); val end = u32(r + 4); val gid = u32(r + 8)
                if (end - start > 0x30000) continue
                for (c in start..end) cmap[c] = gid + (c - start)
            }
        } else if (fmt4 >= 0) {
            val segX2 = u16(fmt4 + 6)
            val ends = fmt4 + 14
            val starts = ends + segX2 + 2
            val deltas = starts + segX2
            val ranges = deltas + segX2
            for (s in 0 until segX2 / 2) {
                val end = u16(ends + 2 * s); val start = u16(starts + 2 * s)
                val delta = s16(deltas + 2 * s); val ro = u16(ranges + 2 * s)
                if (start == 0xFFFF) continue
                for (c in start..end) {
                    val g = if (ro == 0) (c + delta) and 0xFFFF else {
                        val gi = u16(ranges + 2 * s + ro + 2 * (c - start))
                        if (gi == 0) 0 else (gi + delta) and 0xFFFF
                    }
                    if (g != 0) cmap[c] = g
                }
            }
        }
    }

    fun hasChar(cp: Int): Boolean = cmap.containsKey(cp)

    /** Advance width of a character in 1/1000 em (PDF glyph space). */
    fun width(cp: Int): Int {
        val g = cmap[cp] ?: 0
        return advances.getOrElse(g) { advances[0] } * 1000 / unitsPerEm
    }
}

/** WinAnsiEncoding (PDF's standard simple-font encoding): code 128–159 differ from Latin-1. */
object WinAnsi {
    private val high = intArrayOf(
        0x20AC, -1, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, -1, 0x017D, -1,
        -1, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, -1, 0x017E, 0x0178,
    )
    private val toCode = HashMap<Int, Int>().apply { high.forEachIndexed { i, u -> if (u >= 0) put(u, 128 + i) } }

    /** The Unicode code point of a WinAnsi code, or -1. */
    fun unicode(code: Int): Int = when (code) {
        in 32..126, in 160..255 -> code
        in 128..159 -> high[code - 128]
        else -> -1
    }

    /** The WinAnsi code for a code point, or '?' if the encoding has none. */
    fun code(cp: Int): Int = when {
        cp in 32..126 || cp in 160..255 -> cp
        else -> toCode[cp] ?: '?'.code
    }
}
