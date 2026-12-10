package app.signotes.platform

import app.signotes.model.Stroke

/**
 * On-device handwriting recognition. Android: Google ML Kit Digital Ink (a model of about 20 MB
 * per language, downloaded once). iOS: the same ML Kit, with the iPad build. Desktop: not chosen
 * yet; it still searches text recognised on other devices, which arrives through sync.
 */
expect object Handwriting {
    val available: Boolean

    /** Whether the model for [lang] is on this device. */
    suspend fun isReady(lang: String): Boolean

    /** Downloads the model for [lang]; false if that failed or the language isn't supported. */
    suspend fun download(lang: String): Boolean

    /**
     * Text for one line of writing. [width] × [height] is the area it was written in (page units),
     * [preContext] the text just before it, which helps with spacing and word choice.
     */
    suspend fun recognize(lang: String, strokes: List<Stroke>, width: Float, height: Float, preContext: String): String?
}
