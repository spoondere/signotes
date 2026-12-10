@file:OptIn(ExperimentalForeignApi::class)

package app.signotes.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.Security.SecRandomCopyBytes
import platform.Security.kSecRandomDefault
import kotlin.coroutines.resume

/**
 * iOS: secure random is real; AES-GCM is wired up with the iPad build (CryptoKit is Swift-only,
 * so it needs a small Swift bridge). Until then private pages on iOS are hidden, not encrypted.
 */
actual object Crypto {
    actual val available: Boolean = false

    actual fun random(n: Int): ByteArray {
        val out = ByteArray(n)
        if (n > 0) out.usePinned { SecRandomCopyBytes(kSecRandomDefault, n.toULong(), it.addressOf(0)) }
        return out
    }

    actual fun seal(key: ByteArray, plain: ByteArray): ByteArray = error("Encryption is not available on iOS yet")

    actual fun open(key: ByteArray, sealed: ByteArray): ByteArray? = null
}

/** Face ID / Touch ID / passcode via LocalAuthentication. Proves identity; no key wrapping yet. */
actual object Biometrics {
    actual fun available(): Boolean = LAContext().canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, null)

    private suspend fun ask(reason: String): Boolean = suspendCancellableCoroutine { cont ->
        LAContext().evaluatePolicy(LAPolicyDeviceOwnerAuthentication, reason) { ok, _ ->
            if (cont.isActive) cont.resume(ok)
        }
    }

    actual suspend fun enrol(masterKey: ByteArray): String? = if (ask("Turn on Face ID / Touch ID for private pages")) "" else null

    actual suspend fun unlock(blob: String): ByteArray? = if (ask("Unlock private pages")) ByteArray(0) else null

    actual fun forget() {}
}
