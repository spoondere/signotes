package app.signotes.platform

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

actual object Crypto {
    actual val available: Boolean = true
    private val rng = SecureRandom()

    actual fun random(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    actual fun seal(key: ByteArray, plain: ByteArray): ByteArray = sealWith(SecretKeySpec(key, "AES"), plain)

    actual fun open(key: ByteArray, sealed: ByteArray): ByteArray? = openWith(SecretKeySpec(key, "AES"), sealed)

    internal fun sealWith(key: SecretKey, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        return c.iv + c.doFinal(plain)
    }

    internal fun openWith(key: SecretKey, sealed: ByteArray): ByteArray? = try {
        if (sealed.size < 28) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
            c.doFinal(sealed, 12, sealed.size - 12)
        }
    } catch (_: Exception) {
        null
    }
}

actual object Biometrics {
    private const val ALIAS = "signotes_master_wrap"

    private val authenticators: Int
        get() = if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        else BiometricManager.Authenticators.BIOMETRIC_STRONG

    actual fun available(): Boolean =
        BiometricManager.from(AndroidPlatform.context).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    private fun keystoreKey(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .apply {
                if (Build.VERSION.SDK_INT >= 30) {
                    setUserAuthenticationParameters(15, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                } else {
                    @Suppress("DEPRECATION")
                    setUserAuthenticationValidityDurationSeconds(15)
                }
            }
            .build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(spec)
        return gen.generateKey()
    }

    /** Shows the system prompt; true if the user authenticated. */
    private suspend fun prompt(title: String): Boolean {
        val activity = AndroidPlatform.activity as? FragmentActivity ?: return false
        return suspendCancellableCoroutine { cont ->
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (cont.isActive) cont.resume(true)
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Signotes private pages")
                .setAllowedAuthenticators(authenticators)
                .apply { if (Build.VERSION.SDK_INT < 30) setNegativeButtonText("Use password") }
                .build()
            prompt.authenticate(info)
        }
    }

    actual suspend fun enrol(masterKey: ByteArray): String? {
        if (!prompt("Turn on fingerprint unlock")) return null
        return try {
            val key = keystoreKey(create = true) ?: return null
            app.signotes.data.Kdf.hex(Crypto.sealWith(key, masterKey))
        } catch (_: Exception) {
            null
        }
    }

    actual suspend fun unlock(blob: String): ByteArray? {
        if (!prompt("Unlock private pages")) return null
        return try {
            val key = keystoreKey(create = false) ?: return null
            Crypto.openWith(key, app.signotes.data.Kdf.unhex(blob))
        } catch (_: Exception) {
            null
        }
    }

    actual fun forget() {
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
        } catch (_: Exception) {
        }
    }
}
