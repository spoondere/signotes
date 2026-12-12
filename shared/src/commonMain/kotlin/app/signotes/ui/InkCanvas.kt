package app.signotes.ui

import app.signotes.platform.isSecondaryPress
import app.signotes.platform.isMiddlePress

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import app.signotes.platform.PenPredictor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.model.Box
import app.signotes.model.InkPoint
import app.signotes.model.PAGE_W
import app.signotes.platform.FrontInk
import kotlinx.coroutines.launch
import app.signotes.platform.PenGuards
import app.signotes.platform.PenLayer
import app.signotes.platform.PenLayerSpec
import app.signotes.platform.PenSample
import app.signotes.platform.PenStyle
import app.signotes.platform.WinRect
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import app.signotes.state.MAX_ZOOM
import app.signotes.state.MIN_ZOOM
import androidx.compose.ui.input.pointer.PointerEventType
import app.signotes.model.Paper
import app.signotes.model.PaperSpec
import app.signotes.model.PIXEL_MAJOR
import app.signotes.model.Stroke
import app.signotes.model.TextBox
import app.signotes.model.Tool
import app.signotes.model.newId
import app.signotes.state.AppGraph
import app.signotes.state.PageEditor
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The tools in the page header. */
enum class PageTool(val label: String) { Draw("Draw"), Erase("Eraser"), Lasso("Lasso"), Select("Select"), Hand("Hand"), Text("Text") }

enum class LassoMode(val label: String) {
    Box("Box"), Free("Freeform"), Poly("Polygon");

    companion object {
        fun of(s: String) = when (s) { "box" -> Box; "poly" -> Poly; else -> Free }
    }
}

/** Everything that moves every frame while the pen is down. [tick] redraws the live layer. */
private class Live {
    val points = ArrayList<InkPoint>(256)
    var active = false
    var eraser: Offset? = null
    val lasso = ArrayList<Offset>()
    var lassoBox: Pair<Offset, Offset>? = null
    val poly = ArrayList<Offset>()
    var polyHover: Offset? = null
    var dx = 0f
    var dy = 0f
    var resizeW = 0f
    var tick by mutableIntStateOf(0)
}

/**
 * The infinite page: paper, images, ink, text, and the live layer on top (stroke being drawn,
 * lasso, selection box). All drawing is in page units (1000 wide) scaled to the view.
 *
 * Input: the stylus always works the current tool; fingers and mouse do too unless
 * "Stylus only" is on, in which case fingers scroll (and two/three-finger taps undo/redo).
 */
@OptIn(ExperimentalResourceApi::class)
@Composable
fun InkCanvas(
    editor: PageEditor,
    paper: PaperSpec,
    mode: PageTool,
    tool: Tool,
    color: Int,
    width: Float,
    pressureOn: Boolean,
    stylusOnly: Boolean,
    /** Highlighter crossings build up (true) or stay one tone (false). */
    highlightOverlap: Boolean = true,
    /** Right-click on the page (desktop): screen position in the canvas, and the page point. */
    onContextMenu: ((Offset, Offset) -> Unit)? = null,
    lassoMode: LassoMode,
    /** Size, colour and formatting for new text boxes. */
    newText: TextBox,
    modifier: Modifier = Modifier,
    /**
     * Width (px) that "page width fits" refers to: the whole page area, so opening the tool panel
     * (which narrows the canvas) keeps the zoom. 0 = this canvas's own width.
     */
    fitWidth: Float = 0f,
    /** Called when a stroke or erase starts on the page (the page view hides its tool panel). */
    onInk: () -> Unit = {},
    /** The "150% ×" chip at the top right while zoomed (the page view shows its own zoom controls instead on touch devices). */
    zoomChip: Boolean = true,
) {
    BoxWithConstraints(modifier.clipToBounds().background(Sg.paper)) {
        val wPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val hPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val k0 = (if (fitWidth > 0f) fitWidth else wPx) / PAGE_W // pixels per page unit at 100% (page width fits the page area)
        val k = k0 * editor.zoom // pixels per page unit now
        val viewH = hPx / k
        val viewW = wPx / k
        val strokes = editor.strokes
        val texts = editor.texts
        val images = editor.images
        val bottom = max(
            strokes.maxOfOrNull { it.maxY } ?: 0f,
            max(texts.maxOfOrNull { it.y + it.approxHeight() } ?: 0f, images.maxOfOrNull { it.y + it.h } ?: 0f),
        )
        val contentH = max(bottom + viewH * 1.2f, viewH * 2f)
        val maxScroll by rememberUpdatedState((contentH - viewH).coerceAtLeast(0f))
        val kNow by rememberUpdatedState(k)
        val contextNow by rememberUpdatedState(onContextMenu)
        val inkNow by rememberUpdatedState(onInk)
        val k0Now by rememberUpdatedState(k0)
        val dims by rememberUpdatedState(Triple(wPx, hPx, bottom))
        val maxScrollX by rememberUpdatedState((PAGE_W - viewW).coerceAtLeast(0f))
        // Keep the sideways scroll in range after a zoom or a resize; zoomed out, the page sits centred.
        val clampedX = clampScrollX(editor.scrollX, viewW)
        if (clampedX != editor.scrollX) editor.scrollX = clampedX

        /** Zoom to [z] keeping the page point under [focus] (pixels) where it is, then pan by [pan] pixels. */
        fun zoomAt(z: Float, focus: Offset, pan: Offset = Offset.Zero) {
            val k1 = kNow
            val nz = z.coerceIn(MIN_ZOOM, MAX_ZOOM)
            val k2 = k0Now * nz
            val px = focus.x / k1 + editor.scrollX
            val py = focus.y / k1 + editor.scrollY
            editor.zoom = nz
            val (w, h, b) = dims
            val vw = w / k2; val vh = h / k2
            val ch = max(b + vh * 1.2f, vh * 2f)
            editor.scrollX = clampScrollX(px - (focus.x + pan.x) / k2, vw)
            editor.scrollY = (py - (focus.y + pan.y) / k2).coerceIn(0f, (ch - vh).coerceAtLeast(0f))
        }

        // Keyboard zoom (Ctrl+= / Ctrl+- / Ctrl+0) arrives as a command; zoom about the middle of the view.
        LaunchedEffect(editor.zoomCmd) {
            val z = editor.zoomCmd ?: return@LaunchedEffect
            zoomAt(z, Offset(wPx / 2f, hPx / 2f))
            editor.zoomCmd = null
        }

        val hScrollState = rememberScrollableState { delta ->
            val old = editor.scrollX
            val next = if (maxScrollX <= 0f) old else (old - delta / kNow).coerceIn(0f, maxScrollX)
            editor.scrollX = next
            (old - next) * kNow
        }

        val scrollState = rememberScrollableState { delta ->
            val old = editor.scrollY
            val next = (old - delta / kNow).coerceIn(0f, maxScroll)
            editor.scrollY = next
            (old - next) * kNow
        }

        val live = remember { Live() }
        // Palm rejection: when the pen was used in the last moments (touching or hovering), a finger
        // or palm on the screen doesn't draw. A stroke a palm started is dropped when the pen lands.
        val palm = AppGraph.state.prefs.palmRejection
        val lowLatency = AppGraph.state.prefs.lowLatencyInk
        var lastPenAt by remember { mutableStateOf(0L) }
        // Where this canvas sits in the window, for the pen prediction tail.
        var winPos by remember { mutableStateOf(Offset.Zero) }

        // ---- Boox hardware pen layer (milestone 13) ----
        // Pen, pencil and marker in Draw mode: the e-ink firmware draws the stroke as the pen moves;
        // the finished stroke arrives here and is saved like any other. Off while a dialog or menu is
        // open, while typing, or when switched off in Settings.
        val hwTool = mode == PageTool.Draw && (tool == Tool.Pen || tool == Tool.Pencil || tool == Tool.Marker)
        val hwOn = PenLayer.supported && AppGraph.state.prefs.booxPen && hwTool && PenGuards.blockers == 0 && editor.editingText == null
        val hwSpec = if (!hwOn || wPx < 2f) null else PenLayerSpec(
            area = WinRect(winPos.x.toInt(), winPos.y.toInt(), (winPos.x + wPx).toInt(), (winPos.y + hPx).toInt()),
            exclude = PenGuards.excludes.values.toList(),
            argb = color or 0xFF000000.toInt(),
            widthPx = (width * k).coerceAtLeast(1f),
            style = when (tool) {
                Tool.Pencil -> PenStyle.Pencil
                Tool.Marker -> PenStyle.Marker
                else -> if (pressureOn) PenStyle.PenPressure else PenStyle.Pen
            },
        )
        // Settle first (panels slide, the zoom eases): re-arming the layer is slow-ish.
        LaunchedEffect(hwSpec) { if (hwSpec != null) kotlinx.coroutines.delay(150); PenLayer.configure(hwSpec) }
        val hwScope = rememberCoroutineScope()
        val hwStroke by rememberUpdatedState { samples: List<PenSample> ->
            if (hwTool) {
                val pts = samples.map { s ->
                    InkPoint((s.x - winPos.x) / k + editor.scrollX, (s.y - winPos.y) / k + editor.scrollY, if (pressureOn) s.pressure else 0.5f, s.t)
                }
                if (pts.isNotEmpty()) {
                    editor.clearSelection()
                    val usePressure = pressureOn && (tool == Tool.Pen || tool == Tool.Pencil)
                    editor.addStroke(Stroke(newId(), tool, color, width, usePressure, pts))
                }
            }
        }
        DisposableEffect(Unit) {
            PenLayer.onStroke = { hwStroke(it) }
            onDispose { PenLayer.onStroke = null; PenLayer.configure(null) }
        }
        var movingSelection by remember { mutableStateOf(false) }
        val pathCache = remember { HashMap<String, Path>() }
        val eraserR = 9f
        val tm = rememberTextMeasurer(cacheSize = 256)
        val faces = LocalTypefaces.current
        val density = LocalDensity.current

        // decode images once per asset
        val bitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
        LaunchedEffect(images) {
            for (img in images) {
                if (bitmaps.containsKey(img.asset)) continue
                // A private page's images are encrypted: unreadable while locked.
                val bytes = try { AppGraph.repo.readAsset(img.asset) } catch (_: Exception) { null } ?: continue
                try { bitmaps[img.asset] = bytes.decodeToImageBitmap() } catch (_: Exception) { }
            }
        }

        val selection = editor.selection
        val selBox: Box? = if (selection.isEmpty()) null else editor.selectedBox()
        val singleImage = editor.selectedImages.singleOrNull()?.takeIf { selection.size == 1 }
        val editingId = editor.editingText

        // Base layer: paper, images, ink, text.
        Canvas(Modifier.fillMaxSize()) {
            val sy = editor.scrollY
            val sx = editor.scrollX
            // Zoomed out: the margins beside the page in the canvas colour, with a hairline at the page edges.
            if (sx < 0f) {
                val left = -sx * k
                val right = (PAGE_W - sx) * k
                drawRect(Sg.canvas, Offset.Zero, Size(left, size.height))
                drawRect(Sg.canvas, Offset(right, 0f), Size((size.width - right).coerceAtLeast(0f), size.height))
                drawLine(Sg.pageTileLine, Offset(left, 0f), Offset(left, size.height), 1f)
                drawLine(Sg.pageTileLine, Offset(right, 0f), Offset(right, size.height), 1f)
            }
            withTransform({
                translate(-sx * k, -sy * k)
                scale(k, k, Offset.Zero)
            }) {
                drawPaper(paper, sy, viewH)
                val top = sy - 60f
                val bot = sy + viewH + 60f
                val hide = if (movingSelection) selection else emptySet()
                for (img in images) {
                    if (img.id in hide || img.y > bot || img.y + img.h < top) continue
                    drawImageRef(bitmaps[img.asset], img.x, img.y, img.w, img.h)
                }
                val visible = strokes.filter { it.maxY >= top && it.minY <= bot && it.id !in hide }
                drawHighlighters(visible.filter { it.tool == Tool.Highlighter }, highlightOverlap, pathCache)
                for (s in visible) if (s.tool != Tool.Highlighter) drawInk(s, pathCache)
                for (t in texts) {
                    if (t.id == editingId || t.id in hide || t.y > bot) continue
                    drawTextBox(tm, faces, t)
                }
            }
            if (maxScroll > 0f) {
                val trackH = size.height
                val barH = max(40f, trackH * (viewH / contentH))
                val y = (trackH - barH) * (sy / maxScroll)
                drawRect(Sg.Light.ink.copy(alpha = 0.35f), topLeft = Offset(size.width - 5f, y), size = Size(3f, barH))
            }
            if (pathCache.size > strokes.size + 64) {
                val ids = strokes.mapTo(HashSet()) { it.id }
                pathCache.keys.retainAll(ids)
            }
        }

        // Live layer and all input.
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(editor) {
                    // Pinch with two fingers to zoom (1–5×) and pan; Ctrl + wheel zooms on desktop.
                    // Runs first (Initial pass) and consumes the fingers once a pinch starts, so the
                    // stroke a finger had begun is dropped and the scroll and tap gestures stand down.
                    awaitEachGesture {
                        var pinching = false
                        var prevSpan = 0f
                        var prevCentre = Offset.Zero
                        var startSpan = 0f
                        var startCentre = Offset.Zero
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.type == PointerEventType.Scroll && e.keyboardModifiers.isCtrlPressed) {
                                val ch = e.changes.first()
                                val dy = ch.scrollDelta.y
                                if (dy != 0f) zoomAt(editor.zoom * if (dy < 0) 1.1f else 1f / 1.1f, ch.position)
                                ch.consume()
                                continue
                            }
                            val fingers = e.changes.filter { it.pressed && it.type == PointerType.Touch }
                            if (e.changes.none { it.pressed }) break
                            if (fingers.size < 2) {
                                if (pinching && fingers.isEmpty()) break
                                startSpan = 0f
                                continue
                            }
                            val centre = Offset(fingers.map { it.position.x }.average().toFloat(), fingers.map { it.position.y }.average().toFloat())
                            val span = fingers.map { (it.position - centre).getDistance() }.average().toFloat().coerceAtLeast(1f)
                            if (startSpan == 0f) {
                                startSpan = span; startCentre = centre; prevSpan = span; prevCentre = centre
                            }
                            if (!pinching) {
                                val slop = viewConfiguration.touchSlop
                                if (abs(span - startSpan) > slop || (centre - startCentre).getDistance() > slop) {
                                    pinching = true
                                    prevSpan = span; prevCentre = centre
                                }
                            }
                            if (pinching) {
                                zoomAt(editor.zoom * span / prevSpan, prevCentre, centre - prevCentre)
                                prevSpan = span; prevCentre = centre
                                e.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .pointerInput(editor, stylusOnly) {
                    // Two-finger tap = undo, three-finger tap = redo (when fingers don't draw).
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!stylusOnly || first.type != PointerType.Touch) return@awaitEachGesture
                        val starts = HashMap<PointerId, Offset>()
                        starts[first.id] = first.position
                        var maxPointers = 1
                        var moved = 0f
                        var last = first.uptimeMillis
                        var pinched = false
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.changes.any { it.isConsumed }) pinched = true // the zoom gesture took it
                            for (c in e.changes) {
                                if (c.pressed && !starts.containsKey(c.id)) starts[c.id] = c.position
                                starts[c.id]?.let { s -> moved = max(moved, (c.position - s).getDistance()) }
                                last = c.uptimeMillis
                            }
                            maxPointers = max(maxPointers, e.changes.count { it.pressed })
                            if (e.changes.none { it.pressed }) break
                        }
                        if (!pinched && last - first.uptimeMillis < 400 && moved < 30f) {
                            if (maxPointers == 2) editor.undo()
                            if (maxPointers == 3) editor.redo()
                        }
                    }
                }
                .onGloballyPositioned { winPos = it.positionInWindow() }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            if (e.changes.any { it.type == PointerType.Stylus || it.type == PointerType.Eraser }) {
                                lastPenAt = e.changes.first().uptimeMillis
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    // Desktop: drag with the right or middle mouse button to pan,
                    // in any tool. Runs in the Initial pass so nothing else can take the drag first; a right
                    // click that doesn't move still opens the page menu (Modifier.onRightClick).
                    awaitEachGesture {
                        val first = awaitPointerEvent(PointerEventPass.Initial)
                        val ch0 = first.changes.firstOrNull() ?: return@awaitEachGesture
                        if (first.type != PointerEventType.Press) return@awaitEachGesture
                        if (ch0.type != PointerType.Mouse) return@awaitEachGesture
                        if (!isSecondaryPress(first) && !isMiddlePress(first)) return@awaitEachGesture
                        val id = ch0.id
                        val start = ch0.position
                        var last = start
                        var panning = false
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val ch = e.changes.firstOrNull { it.id == id } ?: break
                            if (!panning && (ch.position - start).getDistance() > viewConfiguration.touchSlop) {
                                panning = true
                                last = ch.position
                            }
                            if (panning) {
                                val d = ch.position - last
                                last = ch.position
                                scrollState.dispatchRawDelta(-d.y)
                                hScrollState.dispatchRawDelta(-d.x)
                                ch.consume()
                            }
                            if (!ch.pressed) break
                        }
                    }
                }
                .onRightClick { p -> contextNow?.invoke(p, Offset(p.x / kNow + editor.scrollX, p.y / kNow + editor.scrollY)) }
                .scrollable(scrollState, Orientation.Vertical)
                .scrollable(hScrollState, Orientation.Horizontal, enabled = maxScrollX > 0f)
                .pointerInput(editor, mode, tool, color, width, pressureOn, stylusOnly, lassoMode, newText, palm, lowLatency) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        val type = down.type
                        val eraserEnd = type == PointerType.Eraser
                        val pen = type == PointerType.Stylus || eraserEnd
                        // The Boox pen layer draws this stroke itself (and hands it over on pen-up).
                        // Safety net: the points are kept, and if the layer hasn't handed the stroke over
                        // shortly after pen-up, this copy is saved instead (two misses turn the layer off).
                        if (type == PointerType.Stylus && mode == PageTool.Draw && PenLayer.active &&
                            (tool == Tool.Pen || tool == Tool.Pencil || tool == Tool.Marker)
                        ) {
                            down.consume()
                            inkNow()
                            val t0 = down.uptimeMillis
                            fun pg(o: Offset) = Offset(o.x / kNow + editor.scrollX, o.y / kNow + editor.scrollY)
                            val first = pg(down.position)
                            val pts = arrayListOf(InkPoint(first.x, first.y, down.pressure.coerceIn(0.05f, 1f), 0))
                            val ok = trackDetailed(down.id) { samples, pr ->
                                for ((pos, time) in samples) {
                                    val q = pg(pos)
                                    pts += InkPoint(q.x, q.y, pr.coerceIn(0.05f, 1f), (time - t0).toInt())
                                }
                            }
                            val strokeTool = tool
                            val strokeColor = color
                            val strokeWidth = width
                            val usePressure = pressureOn && (tool == Tool.Pen || tool == Tool.Pencil)
                            if (ok && pts.size > 1) hwScope.launch {
                                kotlinx.coroutines.delay(600)
                                if (PenLayer.lastDeliveryAt < t0) {
                                    editor.addStroke(Stroke(newId(), strokeTool, strokeColor, strokeWidth, usePressure, pts))
                                    PenLayer.missed()
                                }
                            }
                            return@awaitEachGesture
                        }
                        // Desktop: drag with the middle or right mouse button (or a pen's barrel button) to pan.
                        // A right click that doesn't move opens the page's context menu instead.
                        // (Panning itself happens in the Initial-pass handler above; this only keeps the press from drawing.)
                        if (type == PointerType.Mouse && (isMiddlePress(currentEvent) || isSecondaryPress(currentEvent))) {
                            down.consume()
                            track(down.id) { _, _ -> }
                            // A right click that didn't move: Modifier.onRightClick opens the menu.
                            return@awaitEachGesture
                        }
                        if (mode == PageTool.Hand && !eraserEnd) return@awaitEachGesture
                        if (!pen && stylusOnly && type == PointerType.Touch) return@awaitEachGesture
                        if (!pen && palm && type == PointerType.Touch && down.uptimeMillis - lastPenAt < 1_500) return@awaitEachGesture
                        down.consume()

                        val k = kNow // the zoom stays put while one pointer is down (a pinch needs two)
                        fun page(o: Offset) = Offset(o.x / kNow + editor.scrollX, o.y / kNow + editor.scrollY)
                        fun pressureOf(raw: Float) = if (pen) raw.coerceIn(0.05f, 1f) else 0.5f
                        val p0 = page(down.position)
                        val slop = viewConfiguration.touchSlop / k

                        // --- eraser (tool, or the stylus's eraser end) ---
                        if (eraserEnd || (mode == PageTool.Draw && tool == Tool.Eraser)) {
                            inkNow()
                            editor.beginErase()
                            live.eraser = p0
                            editor.eraseAt(p0.x, p0.y, eraserR)
                            live.tick++
                            track(down.id) { pos, _ ->
                                val p = page(pos)
                                live.eraser = p
                                editor.eraseAt(p.x, p.y, eraserR)
                                live.tick++
                            }
                            editor.endErase()
                            live.eraser = null
                            live.tick++
                            return@awaitEachGesture
                        }

                        when (mode) {
                            PageTool.Draw -> {
                                inkNow()
                                editor.clearSelection()
                                val t0 = down.uptimeMillis
                                live.points.clear()
                                live.points.add(InkPoint(p0.x, p0.y, pressureOf(down.pressure), 0))
                                live.active = true
                                live.tick++
                                // Low-latency overlay (Android 10+): opaque tools only, since overlapping
                                // see-through pieces would show darker joins until the stroke is saved.
                                val front = lowLatency && FrontInk.available && (tool == Tool.Pen || tool == Tool.Marker)
                                val frontPressure = pressureOn && tool == Tool.Pen
                                fun frontWidth(pr: Float) = (if (frontPressure) width * (0.3f + 0.7f * pr) else width) * kNow
                                var lastWin = winPos + down.position
                                if (front) {
                                    FrontInk.begin(winPos.x, winPos.y, winPos.x + size.width, winPos.y + size.height, color or 0xFF000000.toInt())
                                    FrontInk.segment(lastWin.x, lastWin.y, lastWin.x, lastWin.y, frontWidth(pressureOf(down.pressure)))
                                }
                                val finished = trackDetailed(down.id) { samples, pr ->
                                    for ((pos, time) in samples) {
                                        val p = page(pos)
                                        val last = live.points.last()
                                        val dx = p.x - last.x
                                        val dy = p.y - last.y
                                        if (dx * dx + dy * dy >= 0.25f) {
                                            live.points.add(InkPoint(p.x, p.y, pressureOf(pr), (time - t0).toInt()))
                                            if (front) {
                                                val w = winPos + pos
                                                FrontInk.segment(lastWin.x, lastWin.y, w.x, w.y, frontWidth(pressureOf(pr)))
                                                lastWin = w
                                            }
                                        }
                                    }
                                    live.tick++
                                }
                                val pts = live.points.toList()
                                live.active = false
                                live.points.clear()
                                // A palm stroke: the pen came down while a finger was "drawing".
                                val palmStroke = !pen && palm && lastPenAt >= down.uptimeMillis
                                if (front) {
                                    // Kept: hide the overlay once the canvas shows the saved stroke. Dropped: hide now.
                                    if (pts.isNotEmpty() && !palmStroke && finished) FrontInk.end() else FrontInk.cancel()
                                }
                                // finished == false: a second finger turned this into a pinch, so drop the stroke.
                                if (pts.isNotEmpty() && !palmStroke && finished) {
                                    if (tool == Tool.Fill) {
                                        if (pts.size >= 3) editor.addStroke(Stroke(newId(), Tool.Fill, color, width, false, pts, fillOf(color)))
                                    } else {
                                        val usePressure = pressureOn && (tool == Tool.Pen || tool == Tool.Pencil)
                                        editor.addStroke(Stroke(newId(), tool, color, width, usePressure, pts))
                                    }
                                }
                                live.tick++
                            }

                            PageTool.Text -> {
                                val hit = editor.textAt(p0.x, p0.y)
                                track(down.id) { _, _ -> }
                                if (hit != null) {
                                    if (hit.id != editor.editingText) editor.beginEditText(hit.id)
                                } else if (editor.editingText != null) {
                                    editor.endTextEdit()
                                } else {
                                    val w = min(620f, PAGE_W - p0.x - 20f).coerceAtLeast(160f)
                                    editor.beginNewText(p0.x.coerceAtMost(PAGE_W - w - 10f), p0.y - newText.size * 0.6f, w, newText)
                                }
                            }

                            PageTool.Select, PageTool.Lasso -> {
                                if (editor.editingText != null) editor.endTextEdit()
                                val box = editor.selectedBox()
                                val img = editor.selectedImages.singleOrNull()?.takeIf { editor.selection.size == 1 }
                                val handleHit = img != null && abs(p0.x - (img.x + img.w)) < 26f / k * density.density && abs(p0.y - (img.y + img.h)) < 26f / k * density.density
                                when {
                                    // resize an image by its corner handle
                                    handleHit && img != null -> {
                                        live.resizeW = img.w
                                        track(down.id) { pos, _ ->
                                            val p = page(pos)
                                            live.resizeW = (p.x - img.x).coerceAtLeast(40f)
                                            live.tick++
                                        }
                                        editor.resizeImage(img.id, live.resizeW)
                                        live.resizeW = 0f
                                        live.tick++
                                    }
                                    // move the selection
                                    box != null && box.contains(p0.x, p0.y, 10f / k) -> {
                                        var dragged = false
                                        track(down.id) { pos, _ ->
                                            val p = page(pos)
                                            live.dx = p.x - p0.x
                                            live.dy = p.y - p0.y
                                            if (!dragged && (abs(live.dx) > slop || abs(live.dy) > slop)) { dragged = true; movingSelection = true }
                                            live.tick++
                                        }
                                        if (dragged) editor.moveSelection(live.dx, live.dy)
                                        else if (mode == PageTool.Select) {
                                            // tap inside a selected text box edits it
                                            editor.selectedTexts.singleOrNull()?.let { editor.beginEditText(it.id) }
                                        }
                                        movingSelection = false
                                        live.dx = 0f; live.dy = 0f
                                        live.tick++
                                    }
                                    mode == PageTool.Select -> {
                                        track(down.id) { _, _ -> }
                                        editor.selectAt(p0.x, p0.y, 10f / k)
                                    }
                                    lassoMode == LassoMode.Poly -> {
                                        track(down.id) { _, _ -> }
                                        val firstPt = live.poly.firstOrNull()
                                        if (firstPt != null && live.poly.size >= 3 && (p0 - firstPt).getDistance() < 28f / k * density.density) {
                                            editor.selectInPolygon(live.poly.map { it.x to it.y })
                                            live.poly.clear()
                                        } else {
                                            if (live.poly.isEmpty()) editor.clearSelection()
                                            live.poly.add(p0)
                                        }
                                        live.tick++
                                    }
                                    lassoMode == LassoMode.Box -> {
                                        editor.clearSelection()
                                        live.lassoBox = p0 to p0
                                        track(down.id) { pos, _ -> live.lassoBox = p0 to page(pos); live.tick++ }
                                        val (a, b) = live.lassoBox!!
                                        live.lassoBox = null
                                        editor.selectInPolygon(listOf(a.x to a.y, b.x to a.y, b.x to b.y, a.x to b.y))
                                        live.tick++
                                    }
                                    else -> {
                                        editor.clearSelection()
                                        live.lasso.clear()
                                        live.lasso.add(p0)
                                        track(down.id) { pos, _ -> live.lasso.add(page(pos)); live.tick++ }
                                        editor.selectInPolygon(live.lasso.map { it.x to it.y })
                                        live.lasso.clear()
                                        live.tick++
                                    }
                                }
                            }

                            PageTool.Hand, PageTool.Erase -> Unit
                        }
                    }
                },
        ) {
            live.tick // redraw while drawing
            val sy = editor.scrollY
            val sx = editor.scrollX
            withTransform({
                translate(-sx * k, -sy * k)
                scale(k, k, Offset.Zero)
            }) {
                // selection being dragged follows the pen
                if (movingSelection) {
                    withTransform({ translate(live.dx, live.dy) }) {
                        for (img in editor.selectedImages) drawImageRef(bitmaps[img.asset], img.x, img.y, img.w, img.h)
                        for (s in editor.selectedStrokes) drawInk(s, null)
                        for (t in editor.selectedTexts) drawTextBox(tm, faces, t)
                    }
                }
                if (live.active && live.points.isNotEmpty()) {
                    val usePressure = pressureOn && (tool == Tool.Pen || tool == Tool.Pencil)
                    val fill = if (tool == Tool.Fill) fillOf(color) else null
                    var pts = live.points.toList()
                    // Pen prediction: a short tail to where the nib is about to be.
                    if (fill == null) PenPredictor.predicted()?.let { w ->
                        val px = (w.x - winPos.x) / k + sx
                        val py = (w.y - winPos.y) / k + sy
                        val last = pts.last()
                        val dx = px - last.x; val dy = py - last.y
                        if (dx * dx + dy * dy < 60f * 60f) pts = pts + InkPoint(px, py, last.p, last.t + 8)
                    }
                    drawInk(Stroke("live", tool, color, width, usePressure, pts, fill), null)
                }
                live.eraser?.let { e -> drawCircle(Sg.Light.mute, eraserR, e, style = DrawStroke(width = 1.2f / k)) }

                // lasso shapes
                val dash = PathEffect.dashPathEffect(floatArrayOf(8f / k, 6f / k))
                val hair = 1.5f / k
                if (live.lasso.size > 1) {
                    val path = Path().apply { moveTo(live.lasso[0].x, live.lasso[0].y); for (p in live.lasso) lineTo(p.x, p.y) }
                    drawPath(path, Sg.acc, style = DrawStroke(hair, pathEffect = dash))
                }
                live.lassoBox?.let { (a, b) ->
                    drawRect(Sg.acc, Offset(min(a.x, b.x), min(a.y, b.y)), Size(abs(b.x - a.x), abs(b.y - a.y)), style = DrawStroke(hair, pathEffect = dash))
                }
                if (live.poly.isNotEmpty() && mode == PageTool.Lasso) {
                    val path = Path().apply { moveTo(live.poly[0].x, live.poly[0].y); for (p in live.poly) lineTo(p.x, p.y) }
                    drawPath(path, Sg.acc, style = DrawStroke(hair * 1.4f))
                    for (p in live.poly) drawCircle(Sg.acc, 4f / k, p)
                    drawCircle(Sg.acc, 9f / k, live.poly[0], style = DrawStroke(hair))
                }

                // selection box (and image resize handle)
                if (selBox != null && (mode == PageTool.Select || mode == PageTool.Lasso)) {
                    val pad = 6f
                    val rw = if (live.resizeW > 0f && singleImage != null) live.resizeW else 0f
                    val r = if (rw > 0f && singleImage != null) Box(singleImage.x, singleImage.y, singleImage.x + rw, singleImage.y + singleImage.h * rw / singleImage.w) else selBox
                    drawRect(
                        Sg.acc, Offset(r.l - pad + live.dx, r.t - pad + live.dy), Size(r.w + 2 * pad, r.h + 2 * pad),
                        style = DrawStroke(2f / k, pathEffect = dash),
                    )
                    if (singleImage != null) {
                        val hs = 14f / k
                        drawRect(Sg.acc, Offset(r.r - hs / 2 + live.dx, r.b - hs / 2 + live.dy), Size(hs, hs))
                    }
                }
            }
        }

        // Inline editor for the text box being typed into.
        if (editingId != null) {
            val t = texts.firstOrNull { it.id == editingId }
            if (t != null) {
                val focus = remember(editingId) { FocusRequester() }
                var value by remember(editingId) { mutableStateOf(TextFieldValue(t.text, editor.textSel)) }
                val fieldSp = { u: Float -> with(density) { (u * k).toSp() } }
                BasicTextField(
                    value = value,
                    onValueChange = { value = it; editor.onFieldValue(it.text, it.selection) },
                    // Styled ranges (bold words, sizes, colours) drawn over the plain text being edited.
                    visualTransformation = { text ->
                        val box = editor.editingBox
                        val shown = if (box != null && box.text == text.text) richText(faces, box, fieldSp) else text
                        androidx.compose.ui.text.input.TransformedText(shown, androidx.compose.ui.text.input.OffsetMapping.Identity)
                    },
                    modifier = Modifier
                        .offset { IntOffset(((t.x - editor.scrollX) * k).roundToInt(), ((t.y - editor.scrollY) * k).roundToInt()) }
                        .width(with(density) { (t.w * k).toDp() })
                        .border(1.dp, Sg.acc.copy(alpha = 0.7f))
                        .focusRequester(focus)
                        .onFocusChanged { editor.onFieldFocus(it.isFocused) }
                        .typingFocus(),
                    textStyle = boxTextStyle(faces, t.font, t.bold, t.italic, t.underline, t.strike, Color(t.color), with(density) { (t.size * k).toSp() }),
                    cursorBrush = SolidColor(Sg.acc),
                )
                LaunchedEffect(editingId) { focus.requestFocus() }
                // After formatting from the side panel: the cursor and the selection come back.
                LaunchedEffect(editor.textRefocus) {
                    if (editor.textRefocus > 0) {
                        val sel = editor.textSel
                        val len = value.text.length
                        value = value.copy(selection = androidx.compose.ui.text.TextRange(sel.start.coerceIn(0, len), sel.end.coerceIn(0, len)))
                        focus.requestFocus()
                    }
                }
            }
        }

        // Zoom level while zoomed in or out (top right, clear of the phone tool sheet); tap to go back to fit width.
        if (zoomChip && kotlin.math.abs(editor.zoom - 1f) > 0.001f) {
            SqButton(
                "${(editor.zoom * 100).roundToInt()}%  ×",
                { zoomAt(1f, Offset(wPx / 2f, 0f)) },
                Modifier.align(Alignment.TopEnd).padding(10.dp),
                minHeight = 34.dp, size = 12.sp,
            )
        }
    }
}

/**
 * Sideways scroll in page units for a view [vw] units wide: within the page when zoomed in; when the
 * view is wider than the page (zoomed out), negative so the page sits in the middle.
 */
private fun clampScrollX(x: Float, vw: Float): Float =
    if (vw >= PAGE_W) -(vw - PAGE_W) / 2f else x.coerceIn(0f, PAGE_W - vw)

/** Semi-transparent version of a colour for filled shapes. */
private fun fillOf(color: Int): Int = (color and 0x00FFFFFF) or (0x59 shl 24)

/** Follows one pointer until it lifts, consuming its events. */
/** Follows one pointer until it lifts. Returns false if a pinch took it over (its changes came consumed). */
private suspend fun AwaitPointerEventScope.track(id: PointerId, onMove: (Offset, Long) -> Unit): Boolean {
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == id } ?: break
        if (ch.isConsumed) return false
        onMove(ch.position, ch.uptimeMillis)
        ch.consume()
        if (!ch.pressed) break
    }
    return true
}

/** Like [track], but passes every historical sample (for smooth ink) and the pressure. */
private suspend fun AwaitPointerEventScope.trackDetailed(id: PointerId, onSamples: (List<Pair<Offset, Long>>, Float) -> Unit): Boolean {
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == id } ?: break
        if (ch.isConsumed) return false
        val samples = ch.historical.map { it.position to it.uptimeMillis } + (ch.position to ch.uptimeMillis)
        onSamples(samples, ch.pressure)
        ch.consume()
        if (!ch.pressed) break
    }
    return true
}

internal fun DrawScope.drawImageRef(bmp: ImageBitmap?, x: Float, y: Float, w: Float, h: Float) {
    if (bmp == null) {
        drawRect(Sg.Light.soft, Offset(x, y), Size(w, h))
        drawRect(Sg.Light.mute, Offset(x, y), Size(w, h), style = DrawStroke(1f))
        return
    }
    drawImage(bmp, dstOffset = IntOffset(x.roundToInt(), y.roundToInt()), dstSize = IntSize(w.roundToInt(), h.roundToInt()))
}

internal fun DrawScope.drawTextBox(tm: TextMeasurer, faces: Map<String, FontFamily>, t: TextBox) {
    if (t.text.isBlank()) return
    val sp = { u: Float -> (u / density / fontScale).sp }
    val style = boxTextStyle(faces, t.font, t.bold, t.italic, t.underline, t.strike, Color(t.color), sp(t.size))
    val r = tm.measure(richText(faces, t, sp), style, constraints = Constraints(maxWidth = t.w.toInt().coerceAtLeast(1)))
    drawText(r, topLeft = Offset(t.x, t.y))
}

/** The page background, from [sy] down [viewH] units, as set on the page (kind, spacing, thickness). */
internal fun DrawScope.drawPaper(spec: PaperSpec, sy: Float, viewH: Float) {
    val gap = spec.spacing
    val w = spec.weight
    val y0 = (sy / gap).toInt() * gap
    val y1 = sy + viewH + gap
    when (spec.kind) {
        Paper.Dots -> {
            val c = Color(0xFFC4C4C4)
            var y = y0
            while (y <= y1) {
                var x = gap / 2
                while (x < PAGE_W) {
                    drawCircle(c, w, Offset(x, y))
                    x += gap
                }
                y += gap
            }
        }
        Paper.Grid -> {
            val c = Color(0xFFE2E2E2)
            var y = y0
            while (y <= y1) { drawLine(c, Offset(0f, y), Offset(PAGE_W, y), w); y += gap }
            var x = 0f
            while (x <= PAGE_W) { drawLine(c, Offset(x, sy), Offset(x, y1), w); x += gap }
        }
        Paper.Pixel -> {
            val fine = Color(0xFFEBEBEB)
            val major = Color(0xFFD2D2D2)
            var i = (sy / gap).toInt()
            var y = i * gap
            while (y <= y1) { drawLine(if (i % PIXEL_MAJOR == 0) major else fine, Offset(0f, y), Offset(PAGE_W, y), w); y += gap; i++ }
            var j = 0
            var x = 0f
            while (x <= PAGE_W) { drawLine(if (j % PIXEL_MAJOR == 0) major else fine, Offset(x, sy), Offset(x, y1), w); x += gap; j++ }
        }
        Paper.Lines -> {
            val c = Color(0xFFDADADA)
            var y = y0
            while (y <= y1) { drawLine(c, Offset(0f, y), Offset(PAGE_W, y), w); y += gap }
            drawLine(Color(0xFFFFC2AE), Offset(70f, sy), Offset(70f, y1), 1f)
        }
        Paper.Clear -> Unit
    }
}

/**
 * Highlighter strokes, drawn before the other ink. With [overlap] each stroke is see-through on its own,
 * so crossings build up. Without it, strokes of the same opacity are drawn solid into one layer and the
 * layer is faded once, so crossings stay a single even tone.
 */
internal fun DrawScope.drawHighlighters(list: List<Stroke>, overlap: Boolean, cache: HashMap<String, Path>?) {
    if (list.isEmpty()) return
    if (overlap) {
        for (s in list) drawInk(s, cache)
        return
    }
    for ((a, group) in list.groupBy { it.inkAlpha }) {
        val pad = group.maxOf { it.width }
        val bounds = Rect(
            group.minOf { it.minX } - pad, group.minOf { it.minY } - pad,
            group.maxOf { it.maxX } + pad, group.maxOf { it.maxY } + pad,
        )
        val canvas = drawContext.canvas
        canvas.saveLayer(bounds, Paint().apply { alpha = a })
        for (s in group) drawInk(s, cache, solid = true)
        canvas.restore()
    }
}

/** Draws one stroke. [solid] ignores the stroke's own opacity (for a layer that is faded as a whole). */
internal fun DrawScope.drawInk(s: Stroke, cache: HashMap<String, Path>?, solid: Boolean = false) {
    val pts = s.points
    if (pts.isEmpty()) return
    val base = Color(s.color).copy(alpha = 1f)
    if (s.fill != null) {
        if (pts.size >= 3) {
            val path = cache?.getOrPut(s.id) { polygonPath(s) } ?: polygonPath(s)
            drawPath(path, Color(s.fill))
            drawPath(path, base, style = DrawStroke(width = s.width, join = StrokeJoin.Round))
        }
        return
    }
    val alpha = if (solid) 1f else s.inkAlpha
    // Pencil: a grain tile tinted with the ink colour, so lines look like graphite on paper tooth.
    val pencil = s.tool == Tool.Pencil
    val brush: Brush = if (pencil) pencilBrush() else SolidColor(base)
    val tint = if (pencil) ColorFilter.tint(base, BlendMode.SrcIn) else null
    if (pts.size == 1) {
        if (pencil) drawCircle(brush, s.width / 2f, Offset(pts[0].x, pts[0].y), alpha = alpha, colorFilter = tint)
        else drawCircle(base.copy(alpha = alpha), s.width / 2f, Offset(pts[0].x, pts[0].y))
        return
    }
    val outline = s.pressure && (s.tool == Tool.Pen || s.tool == Tool.Pencil)
    val path = cache?.getOrPut(s.id) { if (outline) outlinePath(s) else centerPath(s) } ?: if (outline) outlinePath(s) else centerPath(s)
    if (outline) {
        drawPath(path, brush, alpha = alpha, colorFilter = tint)
    } else {
        val cap = if (s.tool == Tool.Highlighter) StrokeCap.Square else StrokeCap.Round
        drawPath(path, brush, alpha = alpha, style = DrawStroke(width = s.width, cap = cap, join = StrokeJoin.Round), colorFilter = tint)
    }
}

private var pencilTile: ImageBitmap? = null
private var pencilShader: Brush? = null

/** A repeating brush of white grain with varying alpha; drawn with a colour tint it becomes pencil. */
private fun pencilBrush(): Brush = pencilShader ?: run {
    val tile = pencilTile ?: makePencilTile().also { pencilTile = it }
    ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)).also { pencilShader = it }
}

/**
 * 48×48 grain, one pixel per page unit: fine noise mixed with a coarser wrap-around noise (paper tooth),
 * plus scattered light specks where the graphite skips. Average alpha is about 0.75.
 */
private fun makePencilTile(): ImageBitmap {
    val n = 48
    val cell = 6
    val g = n / cell
    val rnd = kotlin.random.Random(20261206)
    val coarse = FloatArray(g * g) { rnd.nextFloat() }
    fun c(ix: Int, iy: Int) = coarse[((iy % g + g) % g) * g + ((ix % g + g) % g)]
    val bmp = ImageBitmap(n, n)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), Size(n.toFloat(), n.toFloat())) {
        for (y in 0 until n) for (x in 0 until n) {
            val fx = x.toFloat() / cell; val fy = y.toFloat() / cell
            val x0 = fx.toInt(); val y0 = fy.toInt()
            val tx = fx - x0; val ty = fy - y0
            val top = c(x0, y0) * (1 - tx) + c(x0 + 1, y0) * tx
            val bot = c(x0, y0 + 1) * (1 - tx) + c(x0 + 1, y0 + 1) * tx
            val v = 0.6f * rnd.nextFloat() + 0.4f * (top * (1 - ty) + bot * ty)
            var a = 0.55f + 0.45f * v
            if (rnd.nextFloat() < 0.08f) a *= 0.3f
            drawRect(Color.White.copy(alpha = a), Offset(x.toFloat(), y.toFloat()), Size(1f, 1f), blendMode = BlendMode.Src)
        }
    }
    return bmp
}

private fun polygonPath(s: Stroke): Path {
    val p = s.points
    val path = Path()
    path.moveTo(p[0].x, p[0].y)
    for (i in 1 until p.size) path.lineTo(p[i].x, p[i].y)
    path.close()
    return path
}

/** Smooth centre line through the points (quadratic curves through midpoints). */
private fun centerPath(s: Stroke): Path {
    val p = s.points
    val path = Path()
    path.moveTo(p[0].x, p[0].y)
    for (i in 1 until p.size - 1) {
        val mx = (p[i].x + p[i + 1].x) / 2f
        val my = (p[i].y + p[i + 1].y) / 2f
        path.quadraticTo(p[i].x, p[i].y, mx, my)
    }
    path.lineTo(p.last().x, p.last().y)
    return path
}

/** Filled outline whose width follows pressure, with round ends. */
private fun outlinePath(s: Stroke): Path {
    val p = s.points
    val n = p.size
    val hw = FloatArray(n) { i ->
        val a = p[max(i - 1, 0)].p
        val b = p[i].p
        val c = p[min(i + 1, n - 1)].p
        val pr = (a + 2 * b + c) / 4f
        s.width * (0.3f + 0.7f * pr) / 2f
    }
    val lx = FloatArray(n); val ly = FloatArray(n); val rx = FloatArray(n); val ry = FloatArray(n)
    for (i in 0 until n) {
        val a = p[max(i - 1, 0)]
        val b = p[min(i + 1, n - 1)]
        var dx = b.x - a.x
        var dy = b.y - a.y
        val len = sqrt(dx * dx + dy * dy)
        if (len > 0.0001f) { dx /= len; dy /= len } else { dx = 1f; dy = 0f }
        val nx = -dy * hw[i]
        val ny = dx * hw[i]
        lx[i] = p[i].x + nx; ly[i] = p[i].y + ny
        rx[i] = p[i].x - nx; ry[i] = p[i].y - ny
    }
    val path = Path()
    path.moveTo(lx[0], ly[0])
    for (i in 1 until n) path.lineTo(lx[i], ly[i])
    for (i in n - 1 downTo 0) path.lineTo(rx[i], ry[i])
    path.close()
    path.addOval(Rect(Offset(p[0].x, p[0].y), hw[0]))
    path.addOval(Rect(Offset(p[n - 1].x, p[n - 1].y), hw[n - 1]))
    return path
}
