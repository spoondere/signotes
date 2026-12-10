package app.signotes.export

import app.signotes.platform.Deflate

/** Growable byte buffer with little- and big-endian writers. */
class Bytes(initial: Int = 4096) {
    private var buf = ByteArray(initial)
    var size = 0
        private set

    private fun ensure(n: Int) {
        if (size + n <= buf.size) return
        var cap = buf.size * 2
        while (cap < size + n) cap *= 2
        buf = buf.copyOf(cap)
    }

    fun byte(v: Int) { ensure(1); buf[size++] = v.toByte() }
    fun bytes(b: ByteArray, off: Int = 0, len: Int = b.size - off) { ensure(len); b.copyInto(buf, size, off, off + len); size += len }
    fun ascii(s: String) = bytes(s.encodeToByteArray())
    fun le16(v: Int) { byte(v); byte(v ushr 8) }
    fun le32(v: Int) { le16(v); le16(v ushr 16) }
    fun be32(v: Int) { byte(v ushr 24); byte(v ushr 16); byte(v ushr 8); byte(v) }
    fun toByteArray(): ByteArray = buf.copyOf(size)
}

object Checksums {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun crc32(data: ByteArray, off: Int = 0, len: Int = data.size - off, start: Int = 0): Int {
        var c = start.inv()
        for (i in off until off + len) c = table[(c xor data[i].toInt()) and 0xFF] xor (c ushr 8)
        return c.inv()
    }

    fun adler32(data: ByteArray): Int {
        var a = 1; var b = 0
        var i = 0
        while (i < data.size) {
            val end = minOf(i + 3800, data.size)
            while (i < end) { a += data[i].toInt() and 0xFF; b += a; i++ }
            a %= 65521; b %= 65521
        }
        return (b shl 16) or a
    }
}

/** zlib stream (as PNG and PDF FlateDecode expect): compressed where possible, else stored blocks. */
fun zlib(data: ByteArray): ByteArray {
    val out = Bytes(data.size / 2 + 64)
    out.byte(0x78); out.byte(0x9C)
    val raw = Deflate.compress(data)
    if (raw != null) out.bytes(raw)
    else {
        var i = 0
        do {
            val n = minOf(65535, data.size - i)
            out.byte(if (i + n >= data.size) 1 else 0)
            out.le16(n); out.le16(n.inv())
            out.bytes(data, i, n)
            i += n
        } while (i < data.size)
    }
    out.be32(Checksums.adler32(data))
    return out.toByteArray()
}

/** Writes a ZIP archive in memory. */
class ZipWriter {
    private class Entry(val name: ByteArray, val crc: Int, val csize: Int, val size: Int, val method: Int, val offset: Int)

    private val out = Bytes(64 * 1024)
    private val entries = ArrayList<Entry>()
    private val names = HashSet<String>()

    fun add(path: String, data: ByteArray) {
        if (!names.add(path)) return
        val name = path.encodeToByteArray()
        val crc = Checksums.crc32(data)
        val packed = if (data.size > 64) Deflate.compress(data)?.takeIf { it.size < data.size } else null
        val method = if (packed != null) 8 else 0
        val body = packed ?: data
        val offset = out.size
        out.le32(0x04034b50); out.le16(20); out.le16(0x0800); out.le16(method)
        out.le16(0); out.le16(0x21) // time 00:00, date 1980-01-01
        out.le32(crc); out.le32(body.size); out.le32(data.size)
        out.le16(name.size); out.le16(0)
        out.bytes(name); out.bytes(body)
        entries += Entry(name, crc, body.size, data.size, method, offset)
    }

    fun finish(): ByteArray {
        val cdStart = out.size
        for (e in entries) {
            out.le32(0x02014b50); out.le16(20); out.le16(20); out.le16(0x0800); out.le16(e.method)
            out.le16(0); out.le16(0x21)
            out.le32(e.crc); out.le32(e.csize); out.le32(e.size)
            out.le16(e.name.size); out.le16(0); out.le16(0); out.le16(0); out.le16(0); out.le32(0)
            out.le32(e.offset)
            out.bytes(e.name)
        }
        val cdSize = out.size - cdStart
        out.le32(0x06054b50); out.le16(0); out.le16(0)
        out.le16(entries.size); out.le16(entries.size)
        out.le32(cdSize); out.le32(cdStart); out.le16(0)
        return out.toByteArray()
    }
}

/** Reads a ZIP archive into path → bytes. Entries that can't be read are skipped. */
object ZipReader {
    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun u32(b: ByteArray, i: Int) = u16(b, i) or (u16(b, i + 2) shl 16)

    fun read(zip: ByteArray): Map<String, ByteArray>? {
        var eocd = -1
        var i = zip.size - 22
        while (i >= maxOf(0, zip.size - 65_557)) {
            if (u32(zip, i) == 0x06054b50) { eocd = i; break }
            i--
        }
        if (eocd < 0) return null
        val count = u16(zip, eocd + 10)
        var p = u32(zip, eocd + 16)
        val out = LinkedHashMap<String, ByteArray>()
        repeat(count) {
            if (p + 46 > zip.size || u32(zip, p) != 0x02014b50) return out
            val method = u16(zip, p + 10)
            val csize = u32(zip, p + 20)
            val size = u32(zip, p + 24)
            val nlen = u16(zip, p + 28)
            val xlen = u16(zip, p + 30)
            val clen = u16(zip, p + 32)
            val local = u32(zip, p + 42)
            val name = zip.decodeToString(p + 46, p + 46 + nlen)
            p += 46 + nlen + xlen + clen
            if (local + 30 > zip.size) return@repeat
            val start = local + 30 + u16(zip, local + 26) + u16(zip, local + 28)
            if (start + csize > zip.size || name.endsWith("/")) return@repeat
            val body = zip.copyOfRange(start, start + csize)
            val data = when (method) {
                0 -> body
                8 -> Deflate.decompress(body, size)
                else -> null
            }
            if (data != null) out[name] = data
        }
        return out
    }
}

/** Encodes ARGB pixels as an 8-bit RGBA PNG. */
fun encodePng(argb: IntArray, w: Int, h: Int): ByteArray {
    val raw = ByteArray((w * 4 + 1) * h)
    var o = 0
    for (y in 0 until h) {
        raw[o++] = 0 // filter: none
        val row = y * w
        for (x in 0 until w) {
            val c = argb[row + x]
            raw[o++] = (c ushr 16).toByte(); raw[o++] = (c ushr 8).toByte(); raw[o++] = c.toByte(); raw[o++] = (c ushr 24).toByte()
        }
    }
    val out = Bytes(raw.size / 3 + 1024)
    out.bytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    fun chunk(type: String, data: ByteArray) {
        out.be32(data.size)
        val t = type.encodeToByteArray()
        out.bytes(t); out.bytes(data)
        out.be32(Checksums.crc32(data, start = Checksums.crc32(t)))
    }
    val ihdr = Bytes(13)
    ihdr.be32(w); ihdr.be32(h); ihdr.byte(8); ihdr.byte(6); ihdr.byte(0); ihdr.byte(0); ihdr.byte(0)
    chunk("IHDR", ihdr.toByteArray())
    chunk("IDAT", zlib(raw))
    chunk("IEND", ByteArray(0))
    return out.toByteArray()
}
