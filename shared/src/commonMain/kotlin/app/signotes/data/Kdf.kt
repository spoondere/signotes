package app.signotes.data

/** HMAC-SHA256 and PBKDF2-HMAC-SHA256 in plain Kotlin, so every platform derives the same key. */
object Kdf {
    private const val BLOCK = 64

    fun hmac(key: ByteArray, msg: ByteArray): ByteArray {
        val k = if (key.size > BLOCK) Sha256.digest(key) else key
        val ipad = ByteArray(BLOCK) { i -> ((if (i < k.size) k[i].toInt() else 0) xor 0x36).toByte() }
        val opad = ByteArray(BLOCK) { i -> ((if (i < k.size) k[i].toInt() else 0) xor 0x5c).toByte() }
        return Sha256.digest(opad + Sha256.digest(ipad + msg))
    }

    /** PBKDF2 with HMAC-SHA256 (RFC 8018). */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        val out = ByteArray(length)
        var block = 1
        var pos = 0
        while (pos < length) {
            val intBlock = byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte())
            var u = hmac(password, salt + intBlock)
            val t = u.copyOf()
            for (i in 1 until iterations) {
                u = hmac(password, u)
                for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
            }
            val n = minOf(t.size, length - pos)
            t.copyInto(out, pos, 0, n)
            pos += n
            block++
        }
        return out
    }

    fun hex(b: ByteArray): String = b.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
