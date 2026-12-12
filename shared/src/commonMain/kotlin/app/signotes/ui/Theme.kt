package app.signotes.ui

import app.signotes.model.segments
import app.signotes.state.AppGraph

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.resources.Res
import app.signotes.resources.geistmono_bold
import app.signotes.resources.geistmono_medium
import app.signotes.resources.geistmono_regular
import app.signotes.resources.geistmono_italic
import app.signotes.resources.geistmono_bolditalic
import app.signotes.resources.geist_regular
import app.signotes.resources.geist_bold
import app.signotes.resources.geist_italic
import app.signotes.resources.geist_bolditalic
import app.signotes.resources.geistserif_regular
import app.signotes.resources.geistpixel_square
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import org.jetbrains.compose.resources.Font

/** Black on white, one orange highlight, square corners everywhere. */
/**
 * The app's colours. Light by default; Settings → Appearance → Dark switches the chrome (bars,
 * panels, map, dialogs). Pages keep white paper in both, so ink colours read the same.
 * Each colour is read from the setting when drawn, so switching takes effect at once.
 */
object Sg {
    private val dark: Boolean get() = AppGraph.state.prefs.darkMode

    /** Settings → E-ink display: greys pulled towards black or white, so everything reads on e-paper. */
    val eInk: Boolean get() = AppGraph.state.prefs.eInk

    val ink: Color get() = if (dark) Color(0xFFEDEDED) else Color(0xFF0A0A0A)
    val bg: Color get() = if (dark) Color(0xFF121212) else Color.White
    val acc = Color(0xFFFF6C39)
    val mute: Color get() = when {
        eInk -> if (dark) Color(0xFFD0D0D0) else Color(0xFF333333)
        dark -> Color(0xFF9A9A9A)
        else -> Color(0xFF6B6B6B)
    }
    val soft: Color get() = when {
        eInk -> if (dark) Color(0xFF3A3A3A) else Color(0xFFE2E2E2)
        dark -> Color(0xFF2A2A2A)
        else -> Color(0xFFF0F0F0)
    }
    val dot: Color get() = when {
        eInk -> if (dark) Color(0xFF6A6A6A) else Color(0xFF8A8A8A)
        dark -> Color(0xFF3A3A3A)
        else -> Color(0xFFCFCFCF)
    }
    val ok = Color(0xFF1F9D55)
    val err = Color(0xFFD11111)
    val border = 1.5.dp

    // Map tiles, after the reference tiles: notebooks near-black, pages a pale warm grey with a
    // light hairline. Secondary text is a warm grey on both.

    /** Notebook tiles on the map (and the notebook badge): white on a very dark olive. */
    val notebookTile: Color get() = if (dark) Color(0xFFEDEDE8) else Color(0xFF1F1D07)

    /** Title, code and code box on a notebook tile. */
    val notebookInk: Color get() = if (dark) Color(0xFF111111) else Color.White

    /** Description on a notebook tile: lighter than the other secondary text. */
    val notebookDesc: Color get() = if (eInk) notebookInk else if (dark) Color(0xFF3F3F3B) else Color(0xFFCFCFCA)

    /** Count, date, subheading on a notebook tile. */
    val notebookMute: Color get() = if (eInk) (if (dark) Color(0xFF333333) else Color(0xFFD6D6D6)) else if (dark) Color(0xFF75756F) else Color(0xFF8C8C87)

    /** Map and tree canvas: a warm off-white, so white page tiles stand out. */
    val canvas: Color get() = if (dark) Color(0xFF171714) else if (eInk) Color.White else Color(0xFFF5F5F0)

    /** Page tiles on the map: white at 90% opacity, so the canvas shows through slightly. */
    val pageTile: Color get() = if (dark) (if (eInk) Color(0xFF1E1E1B) else Color(0xE61E1E1B)) else if (eInk) Color.White else Color(0xE6FFFFFF)

    /** Page tile outline (1 px). */
    val pageTileLine: Color get() = if (eInk) ink else if (dark) Color(0xFF3A3A36) else Color(0xFFD9D9D4)

    /** Page tile outline width (screen px at zoom 1): a firm black border on e-ink. */
    val pageTileLineWidth: Float get() = if (eInk) 2.5f else 1f

    /** Secondary text on a page tile: ID, date, subheading. */
    val pageTileMute: Color get() = if (eInk) mute else if (dark) Color(0xFF8C8C87) else Color(0xFF8A8A85)

    /** Title on a page tile. */
    val pageTileInk: Color get() = if (dark) Color(0xFFEDEDE8) else Color(0xFF111111)

    /** Secondary text on cards (subtitles). */
    val sub: Color get() = if (eInk) (if (dark) Color(0xFFE0E0E0) else Color(0xFF222222)) else if (dark) Color(0xFFB5B5B5) else Color(0xFF444444)

    /** Page paper and its ink stay light in both modes. */
    val paper = Color.White

    /** Fixed light colours for exports (PNG, PDF), whatever the app's mode. */
    object Light {
        val ink = Color(0xFF0A0A0A)
        val mute = Color(0xFF6B6B6B)
        val soft = Color(0xFFF0F0F0)
    }
}

val LocalFont = staticCompositionLocalOf<FontFamily> { FontFamily.Monospace }

/** Typefaces for text boxes, by key. Geist Mono is the default. */
val LocalTypefaces = staticCompositionLocalOf<Map<String, FontFamily>> { emptyMap() }

/**
 * Phone layout (milestone 9): true when the window is narrower than 600 dp (a phone, or a tablet
 * split-screen). Screens stack their headers, put tabs and actions into menus, and show the tool
 * panel as a bottom sheet. Tablets and desktop keep the full layout.
 */
val LocalCompact = androidx.compose.runtime.compositionLocalOf { false }

val TYPEFACES = listOf("mono" to "Geist Mono", "sans" to "Geist", "serif" to "Geist Serif", "pixel" to "Geist Pixel")

@Composable
fun SignotesTheme(content: @Composable () -> Unit) {
    val family = FontFamily(
        Font(Res.font.geistmono_regular, FontWeight.Normal),
        Font(Res.font.geistmono_medium, FontWeight.Medium),
        Font(Res.font.geistmono_bold, FontWeight.Bold),
    )
    val faces = mapOf(
        "mono" to FontFamily(
            Font(Res.font.geistmono_regular, FontWeight.Normal),
            Font(Res.font.geistmono_medium, FontWeight.Medium),
            Font(Res.font.geistmono_bold, FontWeight.Bold),
            Font(Res.font.geistmono_italic, FontWeight.Normal, FontStyle.Italic),
            Font(Res.font.geistmono_bolditalic, FontWeight.Bold, FontStyle.Italic),
        ),
        "sans" to FontFamily(
            Font(Res.font.geist_regular, FontWeight.Normal),
            Font(Res.font.geist_bold, FontWeight.Bold),
            Font(Res.font.geist_italic, FontWeight.Normal, FontStyle.Italic),
            Font(Res.font.geist_bolditalic, FontWeight.Bold, FontStyle.Italic),
        ),
        "serif" to FontFamily(Font(Res.font.geistserif_regular, FontWeight.Normal)),
        "pixel" to FontFamily(Font(Res.font.geistpixel_square, FontWeight.Normal)),
    )
    CompositionLocalProvider(
        LocalFont provides family,
        LocalTypefaces provides faces,
        LocalTextSelectionColors provides TextSelectionColors(handleColor = Sg.acc, backgroundColor = Sg.acc.copy(alpha = 0.3f)),
        content = content,
    )
}

@Composable
fun style(size: TextUnit = 14.sp, weight: FontWeight = FontWeight.Normal, color: Color = Sg.ink, align: TextAlign = TextAlign.Start) =
    TextStyle(fontFamily = LocalFont.current, fontSize = size, fontWeight = weight, color = color, textAlign = align)

@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 14.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Sg.ink,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Start,
) {
    BasicText(text, modifier, style = style(size, weight, color, align), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** The dot-matrix background used across the app. */
fun Modifier.dots(spacing: Dp = 22.dp, color: Color = Sg.dot): Modifier = drawBehind {
    val s = spacing.toPx()
    val r = 1.1.dp.toPx()
    var y = s / 2
    while (y < size.height) {
        var x = s / 2
        while (x < size.width) {
            drawCircle(color, r, Offset(x, y))
            x += s
        }
        y += s
    }
}

/** Hard offset shadow, as in the prototype's dialogs and cards. */
fun Modifier.hardShadow(offset: Dp = 6.dp, color: Color = Sg.ink): Modifier = drawBehind {
    val o = offset.toPx()
    drawRect(color, topLeft = Offset(o, o), size = size)
}

/** Square button: bordered, optionally filled orange (accent) or black (selected). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SqButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    minHeight: Dp = 42.dp,
    size: TextUnit = 13.sp,
    /** Long-press (or right-click) action; such buttons show a small corner mark. */
    onLongClick: (() -> Unit)? = null,
) {
    val bg = when { accent -> Sg.acc; selected -> Sg.ink; else -> Sg.bg }
    val fg = when { !enabled -> Sg.mute; selected -> Sg.bg; else -> Sg.ink }
    val click = if (onLongClick != null && enabled) {
        Modifier.onRightClick { onLongClick() }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .drawBehind {
                // Corner mark: this button has more on long-press.
                // (this.size: the button's own `size` parameter, the text size, would shadow DrawScope.size.)
                val m = 5.dp.toPx()
                val inset = 2.dp.toPx()
                val w = this.size.width
                val h = this.size.height
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w - m - inset, h - inset)
                    lineTo(w - inset, h - inset)
                    lineTo(w - inset, h - m - inset)
                    close()
                }
                drawPath(path, fg)
            }
    } else Modifier.clickable(enabled = enabled, onClick = onClick)
    Box(
        modifier
            .defaultMinSize(minHeight = minHeight, minWidth = minHeight)
            .background(bg)
            .border(Sg.border, if (enabled) Sg.ink else Sg.mute)
            .then(click)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, size = size, weight = if (accent) FontWeight.Bold else FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** Square icon button; [content] draws the icon. */
@Composable
fun IconSq(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    side: Dp = 52.dp,
    content: @Composable (tint: Color) -> Unit,
) {
    val tint = when { !enabled -> Sg.mute.copy(alpha = 0.5f); selected -> Sg.bg; else -> Sg.ink }
    Box(
        modifier
            .size(side)
            .background(if (selected) Sg.ink else Sg.bg)
            .border(Sg.border, if (enabled) Sg.ink else Sg.mute.copy(alpha = 0.5f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content(tint) }
}

/** Plain text field in the app style; shows [placeholder] when empty. */
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    size: TextUnit = 15.sp,
    weight: FontWeight = FontWeight.Normal,
    singleLine: Boolean = true,
    bordered: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    password: Boolean = false,
) {
    val st = style(size, weight)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.typingFocus(),
        textStyle = st,
        singleLine = singleLine,
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        cursorBrush = SolidColor(Sg.acc),
        keyboardOptions = keyboardOptions,
        decorationBox = { inner ->
            Box(
                (if (bordered) Modifier.border(Sg.border, Sg.ink).padding(horizontal = 12.dp, vertical = 10.dp) else Modifier),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Txt(placeholder, size = size, weight = weight, color = Sg.mute, maxLines = 1)
                inner()
            }
        },
    )
}

/** Labelled on/off row used in settings and panels. */
@Composable
fun ToggleRow(label: String, note: String?, on: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .border(Sg.border, Sg.ink)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onToggle(!on) }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp).border(Sg.border, Sg.ink).background(if (on) Sg.ink else Sg.bg))
        androidx.compose.foundation.layout.Column(Modifier.padding(start = 12.dp)) {
            Txt(label, weight = FontWeight.Medium)
            if (note != null) Txt(note, size = 12.sp, color = Sg.mute)
        }
    }
}

/** Parses "#RRGGBB" or "#AARRGGBB"; null if invalid. */
fun parseHex(hex: String): Color? {
    val h = hex.trim().removePrefix("#")
    val v = h.toLongOrNull(16) ?: return null
    return when (h.length) {
        6 -> Color(0xFF000000 or v)
        8 -> Color(v)
        else -> null
    }
}

fun Color.toHex(): String {
    val argb = (alpha * 255).toInt() shl 24 or ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()
    return "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
}

/** Text style for a text box's formatting. [fontSize] is supplied by the caller. */
fun boxTextStyle(faces: Map<String, FontFamily>, font: String, bold: Boolean, italic: Boolean, underline: Boolean, strike: Boolean, color: Color, fontSize: TextUnit): TextStyle {
    val deco = when {
        underline && strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
        underline -> TextDecoration.Underline
        strike -> TextDecoration.LineThrough
        else -> TextDecoration.None
    }
    return TextStyle(
        fontFamily = faces[font] ?: faces["mono"],
        fontSize = fontSize,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        textDecoration = deco,
        color = color,
    )
}

/**
 * A text box's text with its styled ranges, for drawing and for the editing field. [sp] turns a size in
 * page units into the font size to draw at (it differs between the canvas, the field and exports).
 */
fun richText(faces: Map<String, FontFamily>, t: app.signotes.model.TextBox, sp: (Float) -> TextUnit): androidx.compose.ui.text.AnnotatedString {
    val b = androidx.compose.ui.text.AnnotatedString.Builder(t.text)
    if (t.runs.isEmpty()) return b.toAnnotatedString()
    for (seg in t.segments()) {
        val st = seg.style
        val ts = boxTextStyle(faces, st.font, st.bold, st.italic, st.underline, st.strike, Color(st.color), sp(st.size))
        b.addStyle(ts.toSpanStyle(), seg.start, seg.end)
    }
    return b.toAnnotatedString()
}

fun argbToHex(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()
