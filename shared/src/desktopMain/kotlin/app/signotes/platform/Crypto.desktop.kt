package app.signotes.platform

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object Crypto {
    actual val available: Boolean = true
    private val rng = SecureRandom()

    actual fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    actual fun seal(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = random(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return iv + c.doFinal(plain)
    }

    actual fun open(key: ByteArray, sealed: ByteArray): ByteArray? = try {
        if (sealed.size < 28) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
            c.doFinal(sealed, 12, sealed.size - 12)
        }
    } catch (_: Exception) {
        null
    }
}

/** Windows Hello / Touch ID on desktop come later; the master password works everywhere. */
actual object Biometrics {
    actual fun available(): Boolean = false
    actual suspend fun enrol(masterKey: ByteArray): String? = null
    actual suspend fun unlock(blob: String): ByteArray? = null
    actual fun forget() {}
}
