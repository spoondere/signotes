package app.signotes.export

import app.signotes.data.Kdf
import app.signotes.platform.Crypto

/**
 * Password-protected Signotes files (milestone 12). The whole ZIP is encrypted:
 *
 *     "SGNX" · version (1 byte) · PBKDF2 rounds (4 bytes, big-endian) · salt (16) · nonce + AES-256-GCM(zip) + tag
 *
 * The key is PBKDF2-HMAC-SHA256 of the file password. It has nothing to do with the master password,
 * so the file can go to another person or device.
 */
object Protect {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'G'.code.toByte(), 'N'.code.toByte(), 'X'.code.toByte())
    private const val VERSION: Byte = 1
    private const val ROUNDS = 120_000
    private const val HEAD = 4 + 1 + 4 + 16

    /** Shortest file password accepted. */
    const val MIN_LENGTH = 6

    val available: Boolean get() = Crypto.available

    fun isProtected(bytes: ByteArray): Boolean =
        bytes.size > HEAD && bytes[0] == MAGIC[0] && bytes[1] == MAGIC[1] && bytes[2] == MAGIC[2] && bytes[3] == MAGIC[3]

    fun protect(plain: ByteArray, password: String): ByteArray {
        val salt = Crypto.random(16)
        val key = Kdf.pbkdf2(password.encodeToByteArray(), salt, ROUNDS, 32)
        val rounds = byteArrayOf((ROUNDS ushr 24).toByte(), (ROUNDS ushr 16).toByte(), (ROUNDS ushr 8).toByte(), ROUNDS.toByte())
        return MAGIC + byteArrayOf(VERSION) + rounds + salt + Crypto.seal(key, plain)
    }

    /** The ZIP inside, or null if the password is wrong (or the file was changed). */
    fun open(bytes: ByteArray, password: String): ByteArray? {
        if (!isProtected(bytes) || bytes[4] != VERSION) return null
        val rounds = ((bytes[5].toInt() and 0xFF) shl 24) or ((bytes[6].toInt() and 0xFF) shl 16) or
            ((bytes[7].toInt() and 0xFF) shl 8) or (bytes[8].toInt() and 0xFF)
        if (rounds <= 0 || rounds > 10_000_000) return null
        val salt = bytes.copyOfRange(9, 25)
        val key = Kdf.pbkdf2(password.encodeToByteArray(), salt, rounds, 32)
        return Crypto.open(key, bytes.copyOfRange(HEAD, bytes.size))
    }
}
