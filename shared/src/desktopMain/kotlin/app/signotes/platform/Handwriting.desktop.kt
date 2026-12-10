package app.signotes.platform

import app.signotes.model.Stroke

// Desktop recognition is an open decision (Windows Ink, a cloud service, or none). Text recognised on other devices still syncs here and is searchable.
actual object Handwriting {
    actual val available: Boolean = false
    actual suspend fun isReady(lang: String): Boolean = false
    actual suspend fun download(lang: String): Boolean = false
    actual suspend fun recognize(lang: String, strokes: List<Stroke>, width: Float, height: Float, preContext: String): String? = null
}
