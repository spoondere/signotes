package app.signotes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import app.signotes.data.SwatchGroup
import app.signotes.model.InkDefaults
import app.signotes.model.Paper
import app.signotes.model.PaperSpec
import app.signotes.model.TextBox
import app.signotes.model.Tool
import app.signotes.state.AppState
import app.signotes.state.PageEditor
import app.signotes.platform.Handwriting
import kotlinx.coroutines.launch
import kotlin.math.round

/** Key in Prefs.colors for the text tool's colour. */
private const val TEXT_KEY = 99

/** Current colour and width for a tool, from saved settings or defaults. */
fun AppState.colorFor(tool: Tool): Int = prefs.colors[tool.code]
    ?: if (tool == Tool.Highlighter) InkDefaults.highlighterSwatches[0] else InkDefaults.swatches[0]

/** The colour new strokes get: for the highlighter, with the opacity setting in the alpha byte. */
fun AppState.inkColorFor(tool: Tool): Int =
    if (tool == Tool.Highlighter) InkDefaults.highlighterInk(colorFor(tool), prefs.highlighterOpacity) else colorFor(tool)

fun AppState.widthFor(tool: Tool): Float = prefs.widths[tool.code] ?: InkDefaults.width(tool)

val AppState.textColor: Int get() = prefs.colors[TEXT_KEY] ?: InkDefaults.swatches[0]

fun AppState.setWidth(tool: Tool, w: Float) = updatePrefs { it.copy(widths = it.widths + (tool.code to w.coerceIn(0.5f, 80f))) }

/** Tools offered in the Draw panel, in order. */
private val drawTools = listOf(Tool.Pen, Tool.Pencil, Tool.Marker, Tool.Highlighter, Tool.Fill)

/**
 * Right-hand panel. Its contents follow the active tool: Draw (pens, swatches, size, pressure),
 * Lasso (shape + actions), Select (actions), Text (size, colour). Paper and Stylus only sit at the bottom.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolPane(
    state: AppState,
    editor: PageEditor,
    mode: PageTool,
    paper: PaperSpec,
    onPaper: (PaperSpec) -> Unit,
    onClose: () -> Unit,
    /** Phone layout: a bottom sheet across the full width instead of a side panel. */
    sheet: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var paperDlg by remember { mutableStateOf(false) }
    Column(
        modifier
            .then(if (sheet) Modifier.fillMaxWidth().fillMaxHeight(0.5f) else Modifier.width(280.dp).fillMaxHeight())
            .background(Sg.bg)
            .drawBehind {
                if (sheet) drawLine(Sg.ink, Offset(0f, 0f), Offset(size.width, 0f), 1.5.dp.toPx())
                else drawLine(Sg.ink, Offset(0f, 0f), Offset(0f, size.height), 1.5.dp.toPx())
            }
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(mode.label, weight = FontWeight.Bold, size = 16.sp, modifier = Modifier.weight(1f))
            SqButton("×", onClose, minHeight = 34.dp)
        }

        when (mode) {
            PageTool.Draw -> DrawSection(state)
            PageTool.Erase -> {
                val w = state.widthFor(Tool.Eraser)
                Txt("Size", size = 12.sp, color = Sg.mute)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SqButton("−", { state.setWidth(Tool.Eraser, w / 1.25f) }, minHeight = 38.dp)
                    Txt((round(w * 10) / 10).toString(), Modifier.width(44.dp), weight = FontWeight.Medium)
                    SqButton("+", { state.setWidth(Tool.Eraser, w * 1.25f) }, minHeight = 38.dp)
                }
                Txt("Erases whole strokes it touches. The pen's eraser end works with any tool.", size = 11.sp, color = Sg.mute)
            }
            PageTool.Lasso -> {
                Txt("Shape", size = 12.sp, color = Sg.mute)
                Row {
                    LassoMode.entries.forEach { m ->
                        SqButton(m.label, { state.updatePrefs { it.copy(lassoMode = m.name.lowercase()) } }, selected = LassoMode.of(state.prefs.lassoMode) == m, minHeight = 36.dp, size = 11.sp)
                    }
                }
                Txt(
                    when (LassoMode.of(state.prefs.lassoMode)) {
                        LassoMode.Box -> "Drag a box around what you want."
                        LassoMode.Free -> "Draw a loop around what you want."
                        LassoMode.Poly -> "Tap the corners; tap the first corner again to close."
                    } + " Drag inside the selection to move it.",
                    size = 11.sp, color = Sg.mute,
                )
                SelectionActions(state, editor)
            }
            PageTool.Select -> {
                Txt("Tap one stroke, text box or image. Drag it to move; tap a selected text box to edit it; drag an image's corner to resize.", size = 11.sp, color = Sg.mute)
                SelectionActions(state, editor)
            }
            PageTool.Text -> {
                Txt("Tap the page to add text, or tap existing text to edit it. Select words to format just them; with nothing selected, formatting applies to the whole box (or to new boxes).", size = 11.sp, color = Sg.mute)
                TextFormatControls(state, editor)
                val has = editor.hasTextTarget
                val shownSize = editor.targetStyle()?.size ?: state.prefs.textSize
                Txt("Size", size = 12.sp, color = Sg.mute)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SqButton("−", {
                        if (has) editor.styleText { it.copy(size = (it.size / 1.15f).coerceAtLeast(8f)) }
                        else state.updatePrefs { it.copy(textSize = (it.textSize / 1.15f).coerceAtLeast(10f)) }
                    }, minHeight = 38.dp)
                    Txt(round(shownSize).toInt().toString(), Modifier.width(40.dp), weight = FontWeight.Medium)
                    SqButton("+", {
                        if (has) editor.styleText { it.copy(size = (it.size * 1.15f).coerceAtMost(160f)) }
                        else state.updatePrefs { it.copy(textSize = (it.textSize * 1.15f).coerceAtMost(110f)) }
                    }, minHeight = 38.dp)
                }
                Txt("Colour", size = 12.sp, color = Sg.mute)
                SwatchRow(state, editor.targetStyle()?.color ?: state.textColor, editable = true) { c ->
                    if (has) editor.styleText { it.copy(color = c) }
                    // The colour also becomes the one for new text, as before.
                    state.updatePrefs { it.copy(colors = it.colors + (TEXT_KEY to c)) }
                }
            }
            PageTool.Hand -> Txt("Drag to scroll the page.", size = 11.sp, color = Sg.mute)
        }

        Box(Modifier.fillMaxWidth().height(1.dp).background(Sg.soft))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("Paper", Modifier.weight(1f), size = 12.sp, color = Sg.mute)
            SqButton(paper.kind.label, { paperDlg = true }, minHeight = 36.dp, size = 12.sp)
        }
        ToggleRow("Stylus only", "Fingers scroll; only the pen draws. Two-finger tap undoes, three-finger tap redoes.", state.prefs.stylusOnly, { v -> state.updatePrefs { it.copy(stylusOnly = v) } }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
    }

    if (paperDlg) PaperDialog(paper, onPaper) { paperDlg = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DrawSection(state: AppState) {
    val tool = state.drawTool().let { if (it in drawTools) it else Tool.Pen }
    val color = state.colorFor(tool)
    val width = state.widthFor(tool)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        drawTools.forEach { t ->
            SqButton(t.label, { state.updatePrefs { it.copy(tool = t.code) } }, selected = t == tool, minHeight = 38.dp, size = 12.sp)
        }
    }
    if (tool != Tool.Eraser) {
        if (tool == Tool.Highlighter) {
            Txt("Colour", size = 12.sp, color = Sg.mute)
            val hl = state.prefs.highlighterSwatches.ifEmpty { InkDefaults.highlighterSwatches }
            SwatchRow(
                selected = color, editable = true, list = hl,
                onChange = { l -> state.updatePrefs { it.copy(highlighterSwatches = l) } },
            ) { c -> state.updatePrefs { it.copy(colors = it.colors + (tool.code to c)) } }
        } else {
            SwatchGroupBar(state)
            SwatchRow(state, color, editable = true) { c -> state.updatePrefs { it.copy(colors = it.colors + (tool.code to c)) } }
        }
    }
    if (tool == Tool.Highlighter) OpacityRow(state)
    Txt("Size", size = 12.sp, color = Sg.mute)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SqButton("−", { state.setWidth(tool, width / 1.25f) }, minHeight = 38.dp)
        Txt((round(width * 10) / 10).toString(), Modifier.width(44.dp), weight = FontWeight.Medium)
        SqButton("+", { state.setWidth(tool, width * 1.25f) }, minHeight = 38.dp)
        Canvas(Modifier.weight(1f).height(38.dp)) {
            val c = if (tool == Tool.Eraser) Sg.mute else Color(color).let { if (tool == Tool.Highlighter) it.copy(alpha = state.prefs.highlighterOpacity) else it }
            val w = (width * size.width / 160f).coerceIn(1f, size.height)
            drawLine(c, Offset(8f, size.height / 2), Offset(size.width - 8f, size.height / 2), w, StrokeCap.Round)
        }
    }
    if (tool == Tool.Pen || tool == Tool.Pencil) {
        ToggleRow("Pressure", "Width follows pen pressure.", state.prefs.pressure, { v -> state.updatePrefs { it.copy(pressure = v) } }, Modifier.fillMaxWidth())
    }
    if (tool == Tool.Highlighter) {
        ToggleRow(
            "Overlaps darken",
            "On: where highlighter strokes cross, the ink builds up. Off: overlaps stay one even tone, like a single pass.",
            state.prefs.highlighterOverlap, { v -> state.updatePrefs { it.copy(highlighterOverlap = v) } }, Modifier.fillMaxWidth(),
        )
    }
    if (tool == Tool.Fill) Txt("Draw a closed shape; it fills with a light version of the colour.", size = 11.sp, color = Sg.mute)
    if (tool == Tool.Pen && Handwriting.available) AutoConvertToggle(state)
}

/** Highlighter opacity, 10–90%; applies to new strokes. */
@Composable
private fun OpacityRow(state: AppState) {
    val o = state.prefs.highlighterOpacity
    Txt("Opacity", size = 12.sp, color = Sg.mute)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SqSlider(o, 0.1f..0.9f, { v -> state.updatePrefs { it.copy(highlighterOpacity = v) } }, Modifier.weight(1f))
        Txt("${round(o * 100).toInt()}%", Modifier.width(44.dp), weight = FontWeight.Medium)
    }
}

/** Square slider: a 2dp track with a filled part and a square thumb. Steps of 5%. */
@Composable
private fun SqSlider(value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    val cur by rememberUpdatedState(onChange)
    fun pick(x: Float, w: Float) {
        val t = ((x - 9f) / (w - 18f)).coerceIn(0f, 1f)
        val v = range.start + t * (range.endInclusive - range.start)
        cur(round(v * 20f) / 20f)
    }
    Canvas(
        modifier.height(38.dp)
            .pointerInput(range) { detectTapGestures { pick(it.x, size.width.toFloat()) } }
            .pointerInput(range) { detectHorizontalDragGestures { ch, _ -> pick(ch.position.x, size.width.toFloat()) } },
    ) {
        val t = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
        val x = 9f + t * (size.width - 18f)
        val y = size.height / 2
        drawLine(Sg.soft, Offset(9f, y), Offset(size.width - 9f, y), 2.dp.toPx())
        drawLine(Sg.acc, Offset(9f, y), Offset(x, y), 2.dp.toPx())
        val h = 8.dp.toPx()
        drawRect(Sg.bg, Offset(x - h, y - h), Size(2 * h, 2 * h))
        drawRect(Sg.ink, Offset(x - h, y - h), Size(2 * h, 2 * h), style = DrawStroke(1.5.dp.toPx()))
    }
}

/** Pen only: writing turns into text after a short pause. */
@Composable
private fun AutoConvertToggle(state: AppState) {
    ToggleRow(
        "Live Handwriting",
        if (state.inkModelReady) "After a short pause, pen writing becomes a text box in the pen's colour. Undo brings the ink back. Drawings stay as ink."
        else "Needs the handwriting model for ${state.prefs.inkLang} (about 20 MB, downloaded once).",
        state.prefs.autoConvert,
        { on ->
            state.setAutoConvert(on)
            if (on && !state.inkModelReady) state.downloadInkModel()
        },
        Modifier.fillMaxWidth(),
    )
    if (state.inkDownloading) Txt("Downloading the model…", size = 11.sp, color = Sg.mute)
    state.inkMessage?.let { Txt(it, size = 11.sp, color = Sg.err) }
}

/** Recolour, size, duplicate and delete for the current selection. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionActions(state: AppState, editor: PageEditor) {
    val sel = editor.selection
    if (sel.isEmpty()) {
        Txt("Nothing selected.", size = 12.sp, color = Sg.mute)
        return
    }
    Txt("${sel.size} selected", weight = FontWeight.Medium)
    if (editor.selectedStrokes.isNotEmpty() || editor.selectedTexts.isNotEmpty()) {
        Txt("Recolour", size = 12.sp, color = Sg.mute)
        SwatchRow(state, null, editable = false) { c -> editor.recolourSelection(c) }
    }
    if (editor.selectedTexts.isNotEmpty()) {
        TextFormatControls(state, editor)
        val size = editor.selectedTexts.first().size
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("Text size", Modifier.weight(1f), size = 12.sp, color = Sg.mute)
            SqButton("−", { editor.setTextSize(size / 1.15f) }, minHeight = 36.dp)
            SqButton("+", { editor.setTextSize(size * 1.15f) }, minHeight = 36.dp)
        }
    }
    if (editor.selectedStrokes.isNotEmpty() && Handwriting.available) ConvertToText(state, editor)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SqButton("Duplicate", { editor.duplicateSelection() }, minHeight = 36.dp, size = 12.sp)
        SqButton("Delete", { editor.deleteSelection() }, minHeight = 36.dp, size = 12.sp)
        SqButton("Deselect", { editor.clearSelection() }, minHeight = 36.dp, size = 12.sp)
    }
}

/** Recognises the selected ink and replaces it with a text box (undo brings the ink back). */
@Composable
private fun ConvertToText(state: AppState, editor: PageEditor) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    fun run() {
        busy = true
        note = null
        scope.launch {
            val lines = state.recogniseSelection(editor)
            busy = false
            if (lines.isNullOrEmpty()) { note = "No writing recognised in the selection."; return@launch }
            val heights = lines.map { it.b - it.t }.sorted()
            val size = (heights[heights.size / 2] * 0.62f).coerceIn(16f, 90f)
            val p = state.prefs
            val template = TextBox("", 0f, 0f, 0f, size, state.textColor, "", p.textFont, p.textBold, p.textItalic, p.textUnderline, p.textStrike)
            editor.convertSelectionToText(lines.joinToString("\n") { it.text }, size, template)
        }
    }
    if (!state.inkModelReady) {
        Txt("Convert to text needs the handwriting model for ${state.prefs.inkLang} (about 20 MB, downloaded once).", size = 12.sp, color = Sg.mute)
        SqButton(if (state.inkDownloading) "Downloading…" else "Download and convert", { state.downloadInkModel { run() } }, minHeight = 36.dp, size = 12.sp, enabled = !state.inkDownloading)
        state.inkMessage?.let { Txt(it, size = 12.sp, color = Sg.err) }
        return
    }
    SqButton(if (busy) "Recognising…" else "Convert to text", { if (!busy) run() }, accent = true, minHeight = 36.dp, size = 12.sp)
    note?.let { Txt(it, size = 12.sp, color = Sg.mute) }
}

/** Typeface plus Bold / Italic / Underline / Strikethrough, for the edited or selected text and for new text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextFormatControls(state: AppState, editor: PageEditor) {
    val p = state.prefs
    // Typing with text selected: the selection's style. Otherwise the box (or the style for new text).
    val target = editor.targetStyle()
    val has = editor.hasTextTarget
    val font = target?.font ?: p.textFont
    val bold = editor.targetAll { it.bold } ?: p.textBold
    val italic = editor.targetAll { it.italic } ?: p.textItalic
    val underline = editor.targetAll { it.underline } ?: p.textUnderline
    val strike = editor.targetAll { it.strike } ?: p.textStrike
    val faces = LocalTypefaces.current

    Txt("Typeface", size = 12.sp, color = Sg.mute)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TYPEFACES.forEach { (key, label) ->
            val sel = key == font
            Box(
                Modifier.background(if (sel) Sg.ink else Sg.bg).border(Sg.border, Sg.ink)
                    .clickable {
                        if (has) editor.styleText { it.copy(font = key) } else state.updatePrefs { it.copy(textFont = key) }
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                androidx.compose.foundation.text.BasicText(label, style = boxTextStyle(faces, key, false, false, false, false, if (sel) Sg.bg else Sg.ink, 13.sp))
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FormatToggle("B", bold, faces, bold = true) {
            if (has) editor.styleText { it.copy(bold = !bold) } else state.updatePrefs { it.copy(textBold = !bold) }
        }
        FormatToggle("I", italic, faces, italic = true) {
            if (has) editor.styleText { it.copy(italic = !italic) } else state.updatePrefs { it.copy(textItalic = !italic) }
        }
        FormatToggle("U", underline, faces, underline = true) {
            if (has) editor.styleText { it.copy(underline = !underline) } else state.updatePrefs { it.copy(textUnderline = !underline) }
        }
        FormatToggle("S", strike, faces, strike = true) {
            if (has) editor.styleText { it.copy(strike = !strike) } else state.updatePrefs { it.copy(textStrike = !strike) }
        }
    }
}

@Composable
private fun FormatToggle(
    letter: String, on: Boolean, faces: Map<String, androidx.compose.ui.text.font.FontFamily>,
    bold: Boolean = false, italic: Boolean = false, underline: Boolean = false, strike: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(42.dp).background(if (on) Sg.ink else Sg.bg).border(Sg.border, Sg.ink).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.text.BasicText(letter, style = boxTextStyle(faces, "sans", bold, italic, underline, strike, if (on) Sg.bg else Sg.ink, 18.sp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwatchBox(c: Int, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Box(
        Modifier
            .size(34.dp)
            .then(if (selected) Modifier.border(2.dp, Sg.ink).padding(4.dp) else Modifier)
            .background(Color(c))
            .border(1.5.dp, Sg.ink)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

/** The active group's swatches; long-press edits one, an empty slot adds one (up to 12). */
@Composable
private fun SwatchRow(state: AppState, selected: Int?, editable: Boolean, onPick: (Int) -> Unit) =
    SwatchRow(selected, editable, state.activeSwatches, { state.setActiveSwatches(it) }, onPick)

/**
 * Up to [MAX_SWATCHES] colours, then dashed empty slots for the unused ones.
 * Long-press edits a colour; tapping an empty slot adds one (when [editable]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwatchRow(selected: Int?, editable: Boolean, list: List<Int>, onChange: (List<Int>) -> Unit, onPick: (Int) -> Unit) {
    var editIdx by remember { mutableStateOf<Int?>(null) } // index, or -1 for a new one
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        list.forEachIndexed { i, c ->
            SwatchBox(c, c == selected, onClick = { onPick(c) }, onLongClick = if (editable) ({ editIdx = i }) else null)
        }
        repeat((MAX_SWATCHES - list.size).coerceAtLeast(0)) { n ->
            EmptySwatch(plus = editable && n == 0, onClick = if (editable) ({ editIdx = -1 }) else null)
        }
    }
    if (editable) Txt("Long-press a swatch to change or remove it. Tap an empty slot to add one.", size = 11.sp, color = Sg.mute)
    editIdx?.let { idx ->
        SwatchDialog(
            initial = if (idx >= 0) list.getOrNull(idx) else null,
            canRemove = idx >= 0 && list.size > 1,
            onSave = { c ->
                val l = list.toMutableList()
                if (idx >= 0) l[idx] = c else l += c
                onChange(l.take(MAX_SWATCHES))
                onPick(c)
            },
            onRemove = { onChange(list.filterIndexed { i, _ -> i != idx }) },
            onDismiss = { editIdx = null },
        )
    }
}

private const val MAX_SWATCHES = 12

/** An unused swatch slot: a dashed square frame. */
@Composable
private fun EmptySwatch(plus: Boolean, onClick: (() -> Unit)?) {
    Box(
        Modifier
            .size(34.dp)
            .drawBehind {
                val w = 1.2.dp.toPx()
                drawRect(
                    Sg.mute, Offset(w / 2, w / 2), Size(size.width - w, size.height - w),
                    style = DrawStroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
                )
            }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) { if (plus) Txt("+", size = 16.sp, color = Sg.mute) }
}

/** Picks the active swatch group; "Groups…" manages them. */
@Composable
private fun SwatchGroupBar(state: AppState) {
    var menu by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    val groups = state.swatchGroups
    val active = state.prefs.activeSwatchGroup.coerceIn(0, groups.size - 1)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) {
            SqButton("${groups[active].name}  ▾", { menu = !menu }, Modifier.fillMaxWidth(), minHeight = 36.dp, size = 12.sp)
            if (menu) {
                Popup(offset = IntOffset(0, 42), onDismissRequest = { menu = false }) {
                    app.signotes.platform.PenBlock()
                    Column(Modifier.widthIn(min = 180.dp, max = 280.dp).heightIn(max = 300.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink).verticalScroll(rememberScrollState())) {
                        groups.forEachIndexed { i, g ->
                            Txt(g.name, Modifier.fillMaxWidth().background(if (i == active) Sg.soft else Sg.bg).clickable { state.setSwatchGroups(groups, i); menu = false }.padding(12.dp), maxLines = 1)
                        }
                    }
                }
            }
        }
        SqButton("Groups…", { manage = true }, minHeight = 36.dp, size = 12.sp)
    }
    if (manage) SwatchGroupsDialog(state) { manage = false }
}

@Composable
private fun SwatchGroupsDialog(state: AppState, onDismiss: () -> Unit) {
    var groups by remember { mutableStateOf(state.swatchGroups) }
    var active by remember { mutableStateOf(state.prefs.activeSwatchGroup.coerceIn(0, groups.size - 1)) }
    SgDialog("Swatch groups", onDismiss, width = 460.dp) {
        Txt("Each group holds up to 12 colours. The selected group shows in the Draw panel.", size = 12.sp, color = Sg.mute)
        groups.forEachIndexed { i, g ->
            Row(
                Modifier.fillMaxWidth().border(if (i == active) 2.dp else 1.dp, if (i == active) Sg.ink else Sg.soft).clickable { active = i }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Field(g.name, { n -> groups = groups.mapIndexed { j, x -> if (j == i) x.copy(name = n.take(24)) else x } }, Modifier.weight(1f), size = 13.sp)
                Row { g.colors.take(6).forEach { c -> Box(Modifier.size(12.dp).background(Color(c))) } }
                SqButton("Copy", { groups = groups + g.copy(name = g.name + " copy") }, minHeight = 32.dp, size = 11.sp)
                SqButton("Delete", {
                    if (groups.size > 1) {
                        groups = groups.filterIndexed { j, _ -> j != i }
                        active = active.coerceAtMost(groups.size - 1)
                    }
                }, minHeight = 32.dp, size = 11.sp, enabled = groups.size > 1)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SqButton("+ New group", { groups = groups + SwatchGroup("Group ${groups.size + 1}", InkDefaults.swatches) })
            Spacer(Modifier.weight(1f))
            SqButton("Cancel", onDismiss)
            SqButton("Save", { state.setSwatchGroups(groups.map { it.copy(name = it.name.ifBlank { "Group" }) }, active); onDismiss() }, accent = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwatchDialog(initial: Int?, canRemove: Boolean, onSave: (Int) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var hex by remember { mutableStateOf(initial?.let { argbToHex(it) } ?: "#") }
    val parsed = parseHex(hex)
    val presets = listOf(
        "#0A0A0A", "#5A5A5A", "#8A8A8A", "#FF6C39", "#F15A24", "#F2992E", "#E6C229", "#8DB34A",
        "#2E86C1", "#1B4F72", "#7C3AED", "#9E0B3E", "#D11111", "#00A6A6", "#6B4226", "#FFFFFF",
    )
    SgDialog(if (initial == null) "Add swatch" else "Change swatch", onDismiss, width = 380.dp) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { p -> Swatch(p, hex.equals(p, true)) { hex = p } }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(40.dp).background(parsed ?: Sg.soft).border(Sg.border, Sg.ink))
            Field(hex, { hex = it.take(7) }, Modifier.width(140.dp), placeholder = "#RRGGBB")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canRemove) SqButton("Remove", { onRemove(); onDismiss() })
            Spacer(Modifier.weight(1f))
            SqButton("Cancel", onDismiss)
            SqButton("Save", {
                parsed?.let { c ->
                    val argb = (0xFF shl 24) or ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
                    onSave(argb)
                    onDismiss()
                }
            }, accent = true, enabled = parsed != null)
        }
    }
}

/**
 * The page background: kind (dot grid, grid, pixel grid, lines, clear), then spacing and thickness for
 * this page. Changes show at once; switching kind starts from that kind's defaults.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaperDialog(paper: PaperSpec, onPaper: (PaperSpec) -> Unit, onDismiss: () -> Unit) {
    SgDialog("Paper", onDismiss, width = 420.dp) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Paper.entries.forEach { pp -> SqButton(pp.label, { if (pp != paper.kind) onPaper(PaperSpec(pp)) }, selected = pp == paper.kind) }
        }
        if (paper.kind.adjustable) {
            fun r1(v: Float) = kotlin.math.round(v * 10f) / 10f
            Txt(if (paper.kind == Paper.Lines) "Line spacing" else "Spacing", size = 12.sp, color = Sg.mute)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SqButton("−", { onPaper(paper.copy(spacing = kotlin.math.round(paper.spacing / 1.2f).coerceIn(PaperSpec.MIN_SPACING, PaperSpec.MAX_SPACING))) }, minHeight = 38.dp, enabled = paper.spacing > PaperSpec.MIN_SPACING)
                Txt(kotlin.math.round(paper.spacing).toInt().toString(), Modifier.width(48.dp), weight = FontWeight.Medium)
                SqButton("+", { onPaper(paper.copy(spacing = kotlin.math.round(paper.spacing * 1.2f + 0.5f).coerceIn(PaperSpec.MIN_SPACING, PaperSpec.MAX_SPACING))) }, minHeight = 38.dp, enabled = paper.spacing < PaperSpec.MAX_SPACING)
                Txt("page units (the page is 1000 wide)", size = 11.sp, color = Sg.mute)
            }
            Txt(if (paper.kind == Paper.Dots) "Dot size" else "Line thickness", size = 12.sp, color = Sg.mute)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SqButton("−", { onPaper(paper.copy(weight = r1((paper.weight - 0.1f).coerceIn(PaperSpec.MIN_WEIGHT, PaperSpec.MAX_WEIGHT)))) }, minHeight = 38.dp, enabled = paper.weight > PaperSpec.MIN_WEIGHT + 0.001f)
                Txt(r1(paper.weight).toString(), Modifier.width(48.dp), weight = FontWeight.Medium)
                SqButton("+", { onPaper(paper.copy(weight = r1((paper.weight + 0.1f).coerceIn(PaperSpec.MIN_WEIGHT, PaperSpec.MAX_WEIGHT)))) }, minHeight = 38.dp, enabled = paper.weight < PaperSpec.MAX_WEIGHT - 0.001f)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (paper.kind.adjustable) SqButton("Reset", { onPaper(PaperSpec(paper.kind)) }, enabled = paper != PaperSpec(paper.kind))
            SqButton("Done", onDismiss, selected = true)
        }
    }
}

// ---------- quick controls on the main ribbon ----------

/** The tool the canvas uses: the eraser in Eraser mode, otherwise the chosen drawing tool. */
fun AppState.drawTool(): Tool = Tool.of(prefs.tool).let { if (it == Tool.Eraser) Tool.Pen else it }

/** S, M and L for a tool: 0.6×, 1× and 2× its default width. */
private val SIZE_STEPS = listOf("S" to 0.6f, "M" to 1f, "L" to 2f)

/**
 * Header shortcuts for Draw and Eraser: the first three colours of the current swatch group (the
 * highlighter's own list for the highlighter) and S / M / L sizes. Fine control stays in the panel.
 */
@Composable
fun QuickInk(state: AppState, tool: Tool, compact: Boolean) {
    val side = if (compact) 30.dp else 26.dp
    val swatches: @Composable () -> Unit = {
        if (tool != Tool.Eraser) {
            val list = if (tool == Tool.Highlighter) state.prefs.highlighterSwatches.ifEmpty { InkDefaults.highlighterSwatches } else state.activeSwatches
            val current = state.colorFor(tool)
            list.take(3).forEach { c ->
                val on = c == current
                Box(
                    Modifier.size(side).background(Color(c))
                        .border(if (on) 3.dp else 1.dp, if (on) Sg.acc else Sg.ink)
                        .clickable { state.updatePrefs { it.copy(colors = it.colors + (tool.code to c)) } },
                )
            }
        }
    }
    val sizes: @Composable () -> Unit = {
        val w = state.widthFor(tool)
        val base = InkDefaults.width(tool)
        SIZE_STEPS.forEach { (label, f) ->
            val target = base * f
            val on = kotlin.math.abs(w - target) <= target * 0.06f
            Box(
                Modifier.size(side).background(if (on) Sg.ink else Sg.bg).border(1.dp, Sg.ink)
                    .clickable { state.setWidth(tool, target) },
                contentAlignment = Alignment.Center,
            ) { Txt(label, size = 11.sp, weight = FontWeight.Bold, color = if (on) Sg.bg else Sg.ink) }
        }
    }
    if (compact) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            swatches(); if (tool != Tool.Eraser) Spacer(Modifier.width(4.dp)); sizes()
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (tool != Tool.Eraser) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { swatches() }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { sizes() }
        }
    }
}
