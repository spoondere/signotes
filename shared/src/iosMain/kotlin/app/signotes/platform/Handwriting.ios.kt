package app.signotes.platform

import app.signotes.model.Stroke

// ML Kit Digital Ink for iOS comes with the iPad build.
actual object Handwriting {
    actual val available: Boolean = false
    actual suspend fun isReady(lang: String): Boolean = false
    actual suspend fun download(lang: String): Boolean = false
    actual suspend fun recognize(lang: String, strokes: List<Stroke>, width: Float, height: Float, preContext: String): String? = null
}
