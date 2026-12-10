package app.signotes.data

import app.signotes.model.InkPoint
import app.signotes.model.Stroke
import app.signotes.model.Tool

/**
 * Binary format for one ink band (chunk-NNN.ink). Shared by every platform, so a file written
 * on an Android tablet opens on iOS or desktop unchanged.
 *
 * Layout (little-endian):
 *   "SGNK" magic, u8 version (=1), varint strokeCount
 *   per stroke: string id, u8 tool, i32 ARGB colour, f32 width, u8 flags (bit0 = pressure, bit1 = filled),
 *               [i32 ARGB fill colour, only if bit1], varint pointCount,
 *               then per point: f32 x, f32 y, u8 pressure (0..255), varint dt (ms since previous point)
 * Version 2 added the fill flag; version 1 files still open.
 */
object InkCodec {
    private const val VERSION = 2
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'G'.code.toByte(), 'N'.code.toByte(), 'K'.code.toByte())

    fun encode(strokes: List<Stroke>): ByteArray {
        val w = ByteWriter(64 + strokes.sumOf { 24 + it.points.size * 10 })
        w.bytes(MAGIC)
        w.u8(VERSION)
        w.varint(strokes.size)
        for (s in strokes) {
            w.string(s.id)
            w.u8(s.tool.code)
            w.i32(s.color)
            w.f32(s.width)
            w.u8((if (s.pressure) 1 else 0) or (if (s.fill != null) 2 else 0))
            s.fill?.let { w.i32(it) }
            w.varint(s.points.size)
            var lastT = 0
            for (p in s.points) {
                w.f32(p.x)
                w.f32(p.y)
                w.u8((p.p.coerceIn(0f, 1f) * 255f + 0.5f).toInt())
                w.varint((p.t - lastT).coerceAtLeast(0))
                lastT = p.t
            }
        }
        return w.toByteArray()
    }

    fun decode(bytes: ByteArray): List<Stroke> {
        val r = ByteReader(bytes)
        val magic = r.bytes(4)
        require(magic.contentEquals(MAGIC)) { "Not a Signotes ink file" }
        val version = r.u8()
        require(version <= VERSION) { "Ink file version $version is newer than this app" }
        val n = r.varint()
        return List(n) {
            val id = r.string()
            val tool = Tool.of(r.u8())
            val color = r.i32()
            val width = r.f32()
            val flags = r.u8()
            val fill = if (flags and 2 == 2) r.i32() else null
            val count = r.varint()
            var t = 0
            val pts = List(count) {
                val x = r.f32()
                val y = r.f32()
                val p = r.u8() / 255f
                t += r.varint()
                InkPoint(x, y, p, t)
            }
            Stroke(id, tool, color, width, flags and 1 == 1, pts, fill)
        }
    }
}

internal class ByteWriter(capacity: Int) {
    private var buf = ByteArray(capacity.coerceAtLeast(16))
    private var size = 0

    private fun ensure(extra: Int) {
        if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
    }

    fun u8(v: Int) { ensure(1); buf[size++] = v.toByte() }

    fun bytes(b: ByteArray) { ensure(b.size); b.copyInto(buf, size); size += b.size }

    fun i32(v: Int) {
        ensure(4)
        buf[size++] = v.toByte(); buf[size++] = (v ushr 8).toByte()
        buf[size++] = (v ushr 16).toByte(); buf[size++] = (v ushr 24).toByte()
    }

    fun f32(v: Float) = i32(v.toRawBits())

    fun varint(value: Int) {
        var v = value
        while (true) {
            if (v and 0x7F.inv() == 0) { u8(v); return }
            u8((v and 0x7F) or 0x80)
            v = v ushr 7
        }
    }

    fun string(s: String) {
        val b = s.encodeToByteArray()
        varint(b.size)
        bytes(b)
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

internal class ByteReader(private val buf: ByteArray) {
    private var pos = 0

    private fun need(n: Int) { if (pos + n > buf.size) throw IllegalStateException("Ink file is cut short") }

    fun u8(): Int { need(1); return buf[pos++].toInt() and 0xFF }

    fun bytes(n: Int): ByteArray { need(n); return buf.copyOfRange(pos, pos + n).also { pos += n } }

    fun i32(): Int {
        need(4)
        val v = (buf[pos].toInt() and 0xFF) or ((buf[pos + 1].toInt() and 0xFF) shl 8) or
            ((buf[pos + 2].toInt() and 0xFF) shl 16) or ((buf[pos + 3].toInt() and 0xFF) shl 24)
        pos += 4
        return v
    }

    fun f32(): Float = Float.fromBits(i32())

    fun varint(): Int {
        var shift = 0
        var result = 0
        while (shift < 35) {
            val b = u8()
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        throw IllegalStateException("Bad number in ink file")
    }

    fun string(): String = bytes(varint()).decodeToString()
}
