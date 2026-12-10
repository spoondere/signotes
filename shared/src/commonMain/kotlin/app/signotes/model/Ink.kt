package app.signotes.model

import kotlin.math.roundToInt

/** Logical page width. Everything on a page is stored in these units, so pages look the same on any screen. */
const val PAGE_W = 1000f

/** Height of one ink band (one chunk file). Fixed units, so bands don't move when the tablet rotates. */
const val BAND_H = 1500f

enum class Tool(val code: Int, val label: String) {
    Pen(0, "Pen"),
    Pencil(1, "Pencil"),
    Marker(2, "Marker"),
    Highlighter(3, "Highlighter"),
    Eraser(4, "Eraser"),
    /** Draws a closed shape filled with the colour. */
    Fill(5, "Fill");

    val draws: Boolean get() = this != Eraser

    companion object {
        fun of(code: Int): Tool = entries.firstOrNull { it.code == code } ?: Pen
    }
}

/**
 * Page backgrounds. [defSpacing] (page units between dots / lines) and [defWeight] (dot radius or line
 * width) are the defaults; a page can change both (see [PaperSpec]).
 */
enum class Paper(val label: String, val defSpacing: Float, val defWeight: Float) {
    Dots("Dot grid", 25f, 1.3f),
    Grid("Grid", 25f, 0.8f),
    /** A fine square grid (pixel-art paper): every [PIXEL_MAJOR]th line a little stronger. */
    Pixel("Pixel grid", 10f, 0.5f),
    Lines("Lines", 32f, 0.9f),
    Clear("Clear", 25f, 1f);

    /** Whether spacing and thickness mean anything for this paper. */
    val adjustable: Boolean get() = this != Clear

    companion object {
        fun of(name: String?): Paper = entries.firstOrNull { it.name.equals(name?.substringBefore(';'), ignoreCase = true) } ?: Dots
    }
}

/** Every this many pixel-grid cells, a stronger line. */
const val PIXEL_MAJOR = 8

/**
 * A page's background: the kind plus its spacing and thickness. Stored in the page's `paper` field as
 * "grid" (defaults) or "grid;20;1.2", so pages from before keep working.
 */
data class PaperSpec(val kind: Paper, val spacing: Float = kind.defSpacing, val weight: Float = kind.defWeight) {
    fun encode(): String {
        val k = kind.name.lowercase()
        return if (spacing == kind.defSpacing && weight == kind.defWeight) k else "$k;${fmt(spacing)};${fmt(weight)}"
    }

    private fun fmt(v: Float): String = ((v * 100).roundToInt() / 100f).toString().removeSuffix(".0")

    companion object {
        const val MIN_SPACING = 4f
        const val MAX_SPACING = 120f
        const val MIN_WEIGHT = 0.2f
        const val MAX_WEIGHT = 5f

        fun parse(s: String?): PaperSpec {
            val kind = Paper.of(s)
            val parts = s?.split(';') ?: emptyList()
            return PaperSpec(
                kind,
                parts.getOrNull(1)?.toFloatOrNull()?.coerceIn(MIN_SPACING, MAX_SPACING) ?: kind.defSpacing,
                parts.getOrNull(2)?.toFloatOrNull()?.coerceIn(MIN_WEIGHT, MAX_WEIGHT) ?: kind.defWeight,
            )
        }
    }
}

/** One sampled point. x/y in page units, p = pressure 0..1, t = ms since the stroke started. */
class InkPoint(val x: Float, val y: Float, val p: Float, val t: Int)

/** A finished stroke. Immutable: edits replace the whole stroke, which keeps undo simple. */
class Stroke(
    val id: String,
    val tool: Tool,
    /** ARGB colour. */
    val color: Int,
    /** Base width in page units. */
    val width: Float,
    /** Whether width follows pressure. */
    val pressure: Boolean,
    val points: List<InkPoint>,
    /** Fill colour (ARGB) for closed shapes drawn with the Fill tool; null = not filled. */
    val fill: Int? = null,
) {
    val minX: Float = points.minOfOrNull { it.x } ?: 0f
    val maxX: Float = points.maxOfOrNull { it.x } ?: 0f
    val minY: Float = points.minOfOrNull { it.y } ?: 0f
    val maxY: Float = points.maxOfOrNull { it.y } ?: 0f

    /** The band (chunk) this stroke is stored in: the band its top edge falls in. */
    val band: Int get() = (minY / BAND_H).toInt().coerceAtLeast(0)

    /** Copy moved by (dx, dy) with a new id (so cached drawing paths are rebuilt). */
    fun moved(dx: Float, dy: Float, newId: String): Stroke =
        Stroke(newId, tool, color, width, pressure, points.map { InkPoint(it.x + dx, it.y + dy, it.p, it.t) }, fill)

    fun recoloured(c: Int, newId: String): Stroke {
        // A highlighter keeps its own opacity (held in the colour's alpha byte).
        val col = if (tool == Tool.Highlighter) (c and 0x00FFFFFF) or (color and 0xFF000000.toInt()) else c
        return Stroke(newId, tool, col, width, pressure, points, if (fill != null) (c and 0x00FFFFFF) or (0x59 shl 24) else null)
    }

    /**
     * Drawing opacity. Highlighters carry theirs in the colour's alpha byte (set by the opacity slider);
     * an alpha of 255 is a stroke from before the slider and keeps the old 38%.
     */
    val inkAlpha: Float
        get() = when (tool) {
            Tool.Highlighter -> ((color ushr 24) and 255).let { if (it == 255) InkDefaults.HIGHLIGHTER_ALPHA else it / 255f }
            Tool.Pencil -> InkDefaults.PENCIL_ALPHA
            else -> 1f
        }
}

/** Default tool settings, matching the prototype. */
object InkDefaults {
    const val HIGHLIGHTER_ALPHA = 0.38f
    const val PENCIL_ALPHA = 0.82f

    /** Highlighter colour with its opacity (0.1–0.9) in the alpha byte. */
    fun highlighterInk(rgb: Int, opacity: Float): Int =
        (rgb and 0x00FFFFFF) or ((opacity.coerceIn(0.1f, 0.9f) * 255f + 0.5f).toInt() shl 24)

    val swatches: List<Int> = listOf(
        0xFF0A0A0A.toInt(), 0xFFFF6C39.toInt(), 0xFF2E86C1.toInt(), 0xFF8DB34A.toInt(),
        0xFF9E0B3E.toInt(), 0xFFF2992E.toInt(), 0xFF7C3AED.toInt(), 0xFF8A8A8A.toInt(),
    )
    val highlighterSwatches: List<Int> = listOf(
        0xFFFFE14D.toInt(), 0xFF8EF0A0.toInt(), 0xFF8ED8FF.toInt(), 0xFFFFA8D8.toInt(),
    )

    fun width(tool: Tool): Float = when (tool) {
        Tool.Pen -> 3.2f
        Tool.Pencil -> 2.2f
        Tool.Marker -> 7f
        Tool.Highlighter -> 22f
        Tool.Eraser -> 18f
        Tool.Fill -> 2.5f
    }
}
