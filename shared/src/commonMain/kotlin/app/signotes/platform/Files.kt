package app.signotes.platform

import androidx.compose.runtime.Composable

/** Raw DEFLATE (no zlib header). Used by the ZIP, PNG and PDF writers. */
expect object Deflate {
    /** Compressed bytes, or null where compression isn't available (data is then stored uncompressed). */
    fun compress(data: ByteArray): ByteArray?

    /** Decompressed bytes ([size] = expected length), or null if unsupported or corrupt. */
    fun decompress(data: ByteArray, size: Int): ByteArray?
}

/** Whether this platform can save and open files yet (iOS arrives with the iPad build). */
expect val fileDialogsAvailable: Boolean

/**
 * Returns a function that asks where to save a file, then writes it.
 * [onDone] gets true when written, false when cancelled or failed.
 */
@Composable
expect fun rememberFileSaver(onDone: (Boolean) -> Unit): (name: String, mime: String, bytes: ByteArray) -> Unit

/** Returns a function that asks for a file to open; [onOpened] gets its name and bytes. */
@Composable
expect fun rememberFileOpener(onOpened: (name: String, bytes: ByteArray) -> Unit): () -> Unit
