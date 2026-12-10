package app.signotes.platform

import androidx.compose.runtime.Composable

// iOS: files are stored uncompressed (still valid ZIP, PNG and PDF) until zlib is wired in, and
// the save / open sheets (UIDocumentPickerViewController) come with the iPad build.
actual object Deflate {
    actual fun compress(data: ByteArray): ByteArray? = null
    actual fun decompress(data: ByteArray, size: Int): ByteArray? = null
}

actual val fileDialogsAvailable: Boolean = false

@Composable
actual fun rememberFileSaver(onDone: (Boolean) -> Unit): (name: String, mime: String, bytes: ByteArray) -> Unit = { _, _, _ -> onDone(false) }

@Composable
actual fun rememberFileOpener(onOpened: (name: String, bytes: ByteArray) -> Unit): () -> Unit = {}
