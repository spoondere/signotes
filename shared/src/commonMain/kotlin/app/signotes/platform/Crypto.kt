package app.signotes.platform

/**
 * AES-256-GCM and secure random bytes from the operating system.
 * Output of [seal] is nonce (12 bytes) followed by ciphertext and tag.
 */
expect object Crypto {
    /** False where encryption isn't wired up yet (iOS, until the iPad build). */
    val available: Boolean

    fun random(n: Int): ByteArray

    fun seal(key: ByteArray, plain: ByteArray): ByteArray

    /** Null if the key is wrong or the data was changed. */
    fun open(key: ByteArray, sealed: ByteArray): ByteArray?
}

/**
 * Fingerprint / face / device PIN. On Android the master key is wrapped by a Keystore key that
 * only works right after the user authenticates, so the biometric check is tied to the key.
 */
expect object Biometrics {
    fun available(): Boolean

    /** Asks the user to authenticate, then wraps [masterKey]. Returns the blob to store, or null if cancelled. */
    suspend fun enrol(masterKey: ByteArray): String?

    /** Asks the user to authenticate and returns the master key (empty on platforms without encryption), or null. */
    suspend fun unlock(blob: String): ByteArray?

    fun forget()
}
