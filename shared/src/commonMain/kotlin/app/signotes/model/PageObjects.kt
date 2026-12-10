package app.signotes.model

import kotlinx.serialization.Serializable

/**
 * Typed text and images on a page. Stored per page in objects.json next to the ink bands,
 * so the sync manifest can carry them as-is. Positions and sizes are in page units.
 */
@Serializable
data class TextBox(
    val id: String,
    /** Top-left corner. */
    val x: Float,
    val y: Float,
    /** Wrapping width. */
    val w: Float,
    val size: Float,
    /** ARGB. */
    val color: Int,
    val text: String,
    /** Typeface key: mono (Geist Mono, default), sans (Geist), serif (Geist Serif), pixel (Geist Pixel). */
    val font: String = "mono",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** Styled ranges of [text] that differ from the box's own style (bold words, a bigger heading…). */
    val runs: List<TextRun> = emptyList(),
) {
    /** Approximate height used for hit testing and selection (one line per wrapped row). */
    fun approxHeight(): Float {
        val big = maxOf(size, runs.maxOfOrNull { it.size ?: 0f } ?: 0f)
        val charsPerLine = (w / (big * 0.6f)).coerceAtLeast(1f)
        val lines = text.split('\n').sumOf { line -> maxOf(1, kotlin.math.ceil(line.length / charsPerLine).toInt()) }
        return lines * big * 1.35f
    }
}

@Serializable
data class ImageRef(
    val id: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    /** File name in the assets folder: <sha256>.<ext>. */
    val asset: String,
)

@Serializable
data class PageObjects(
    val version: Int = 1,
    val texts: List<TextBox> = emptyList(),
    val images: List<ImageRef> = emptyList(),
)

/** Axis-aligned box in page units. */
data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun contains(x: Float, y: Float, pad: Float = 0f) = x >= l - pad && x <= r + pad && y >= t - pad && y <= b + pad
    fun union(o: Box) = Box(minOf(l, o.l), minOf(t, o.t), maxOf(r, o.r), maxOf(b, o.b))
    val w get() = r - l
    val h get() = b - t
}

fun Stroke.box() = Box(minX - width / 2, minY - width / 2, maxX + width / 2, maxY + width / 2)
fun TextBox.box() = Box(x, y, x + w, y + approxHeight())
fun ImageRef.box() = Box(x, y, x + w, y + h)
