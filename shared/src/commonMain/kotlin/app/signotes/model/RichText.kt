package app.signotes.model

import kotlinx.serialization.Serializable

/**
 * A styled range [start, end) of a text box. Null fields keep the box's own style, so a box without
 * runs looks exactly as before.
 */
@Serializable
data class TextRun(
    val start: Int,
    val end: Int,
    val font: String? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean? = null,
    val strike: Boolean? = null,
    val color: Int? = null,
    val size: Float? = null,
)

/** The full style of one character. */
data class CharStyle(
    val font: String,
    val bold: Boolean,
    val italic: Boolean,
    val underline: Boolean,
    val strike: Boolean,
    val color: Int,
    val size: Float,
)

/** A stretch of text in one style. */
data class StyledSegment(val start: Int, val end: Int, val style: CharStyle)

val TextBox.baseStyle: CharStyle get() = CharStyle(font, bold, italic, underline, strike, color, size)

private fun TextRun.applyTo(s: CharStyle) = CharStyle(
    font ?: s.font, bold ?: s.bold, italic ?: s.italic, underline ?: s.underline, strike ?: s.strike, color ?: s.color, size ?: s.size,
)

/** Every character's style. */
fun TextBox.charStyles(): List<CharStyle> {
    val base = baseStyle
    if (runs.isEmpty()) return List(text.length) { base }
    val a = Array(text.length) { base }
    for (r in runs) for (i in r.start.coerceAtLeast(0) until r.end.coerceAtMost(text.length)) a[i] = r.applyTo(a[i])
    return a.toList()
}

/** The text in stretches of one style each (one segment for a box without runs). */
fun TextBox.segments(): List<StyledSegment> {
    if (text.isEmpty()) return emptyList()
    if (runs.isEmpty()) return listOf(StyledSegment(0, text.length, baseStyle))
    val st = charStyles()
    val out = ArrayList<StyledSegment>()
    var from = 0
    for (i in 1..st.size) if (i == st.size || st[i] != st[from]) { out += StyledSegment(from, i, st[from]); from = i }
    return out
}

/** Sets [newText] with one style per character, storing only what differs from the box's own style. */
fun TextBox.withCharStyles(newText: String, styles: List<CharStyle>): TextBox {
    val base = baseStyle
    val runs = ArrayList<TextRun>()
    var i = 0
    while (i < styles.size) {
        val s = styles[i]
        var j = i + 1
        while (j < styles.size && styles[j] == s) j++
        if (s != base) runs += TextRun(
            i, j,
            font = s.font.takeIf { it != base.font }, bold = s.bold.takeIf { it != base.bold },
            italic = s.italic.takeIf { it != base.italic }, underline = s.underline.takeIf { it != base.underline },
            strike = s.strike.takeIf { it != base.strike }, color = s.color.takeIf { it != base.color },
            size = s.size.takeIf { it != base.size },
        )
        i = j
    }
    return copy(text = newText, runs = runs)
}

/**
 * Restyles [start, end) with [op]. An empty range restyles the whole box (its own style and every run),
 * so a box picked with Select, or one being typed in with no selection, changes as a whole.
 */
fun TextBox.restyled(start: Int, end: Int, op: (CharStyle) -> CharStyle): TextBox {
    val styles = charStyles()
    if (start >= end) {
        val b = op(baseStyle)
        val whole = copy(font = b.font, bold = b.bold, italic = b.italic, underline = b.underline, strike = b.strike, color = b.color, size = b.size)
        return whole.withCharStyles(text, styles.map(op))
    }
    val a = start.coerceIn(0, text.length)
    val z = end.coerceIn(a, text.length)
    return withCharStyles(text, styles.mapIndexed { i, s -> if (i in a until z) op(s) else s })
}

/**
 * The text changed to [newText] while typing: keeps every untouched character's style, and gives typed
 * characters [typing] (or the style of the character before them).
 */
fun TextBox.edited(newText: String, typing: CharStyle? = null): TextBox {
    if (runs.isEmpty() && (typing == null || typing == baseStyle)) return copy(text = newText)
    val old = text
    var p = 0
    val maxP = minOf(old.length, newText.length)
    while (p < maxP && old[p] == newText[p]) p++
    var s = 0
    while (s < minOf(old.length, newText.length) - p && old[old.length - 1 - s] == newText[newText.length - 1 - s]) s++
    val styles = charStyles()
    val inherit = typing ?: styles.getOrNull(p - 1) ?: styles.getOrNull(p) ?: baseStyle
    val inserted = newText.length - p - s
    val next = styles.subList(0, p) + List(inserted) { inherit } + styles.subList(old.length - s, old.length)
    return withCharStyles(newText, next)
}

/** The style shown for [start, end): the first selected character's, or the one before the caret. */
fun TextBox.styleAt(start: Int, end: Int): CharStyle {
    val st = charStyles()
    if (st.isEmpty()) return baseStyle
    return if (end > start) st.getOrNull(start) ?: baseStyle else st.getOrNull(start - 1) ?: st.getOrNull(start) ?: baseStyle
}

/** Whether every character in [start, end) matches [test] (the whole box for an empty range). */
fun TextBox.allMatch(start: Int, end: Int, test: (CharStyle) -> Boolean): Boolean {
    val st = charStyles()
    if (start >= end) return test(baseStyle) && st.all(test)
    return (start until end.coerceAtMost(st.size)).all { test(st[it]) }
}
