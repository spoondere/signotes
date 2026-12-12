package app.signotes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import app.signotes.state.AppGraph
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerType
import app.signotes.platform.isSecondaryPress
import app.signotes.platform.isMiddlePress
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import app.signotes.data.PageEntity
import app.signotes.map.Kind
import app.signotes.map.MapData
import app.signotes.map.MapState
import app.signotes.map.Node
import app.signotes.map.NOTEBOOK_TILE
import app.signotes.map.PAGE_TILE
import app.signotes.map.COMPACT_PAGE_TILE
import app.signotes.model.dotDate
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.min

/** What a long-press on the map refers to. */
sealed class MapTarget {
    data class Notebook(val id: String) : MapTarget()
    data class Page(val id: String) : MapTarget()
    data class Group(val id: String) : MapTarget()
    data class Folder(val id: String) : MapTarget()
    /** Empty space (right-click on desktop): new notebook or page there. World position. */
    data class Empty(val wx: Float, val wy: Float) : MapTarget()
}

class MapActions(
    val openPage: (String) -> Unit,
    val enterNotebook: (String) -> Unit,
    val menu: (MapTarget, Offset) -> Unit,
    val renameGroup: (String) -> Unit,
    val renameFolder: (String) -> Unit,
    /** Links two pages (from "Link to…" or a link dragged from a tile's edge). */
    val link: (String, String) -> Unit = { _, _ -> },
)

/**
 * The map canvas. Library: folders, notebooks, loose pages. Inside a notebook: pages, groups,
 * grey tiles for links to other notebooks. Pinch or mouse wheel zooms; drag empty space to pan;
 * drag a tile to move it; tap to open; long-press for a menu. [actions] = null draws a static map.
 */
@Composable
fun MapView(
    map: MapState,
    data: MapData,
    scene: String?,
    compactPages: Boolean,
    showLinks: Boolean,
    actions: MapActions?,
    modifier: Modifier = Modifier,
    drift: Boolean = false,
) {
    // Ghost tiles (pages linked from elsewhere) show only with links.
    LaunchedEffect(data, scene, compactPages, showLinks) { map.sync(data, scene, compactPages, ghosts = showLinks) }
    SideEffect { map.drift = drift }
    LaunchedEffect(map.wake) {
        while (map.needsFrames()) {
            val more = withFrameNanos { map.frame(it) }
            if (!more) break
        }
    }
    val tm = rememberTextMeasurer(cacheSize = 512)
    val font = LocalFont.current

    // Keep the gesture handlers alive across recompositions; they read the latest callbacks.
    val current by rememberUpdatedState(actions)
    // clipToBounds: nothing on the map may draw over the toolbar or outside its area.
    // Where the map sits in the window, so opening a page can zoom out of the tapped tile.
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    var m = modifier.fillMaxSize().clipToBounds()
        .onSizeChanged { map.setViewSize(it.width.toFloat(), it.height.toFloat()) }
        .onGloballyPositioned { rootPos = it.positionInRoot() }
    if (actions != null) m = m
        .onRightClick { pos ->
            val a = current ?: return@onRightClick
            val (wx, wy) = map.toWorld(pos.x, pos.y)
            a.menu(map.targetAt(wx, wy), pos)
        }
        .mapGestures(map, { rootPos }) { current }.mapWheel(map)

    Canvas(m) {
        map.tick // redraw on every map change
        // Clip explicitly as well as via the modifier, so tiles can never paint over the toolbars.
        clipRect { drawMap(map, data, Ink(tm, font), showLinks) }
    }
}

// ------------------------------------------------------------------ gestures

/** What a menu at world point (wx, wy) is about: a tile, a group, a folder, or empty space. */
private fun MapState.targetAt(wx: Float, wy: Float): MapTarget {
    val node = hitNode(wx, wy)
    if (node != null) return when (node.kind) {
        Kind.Notebook -> MapTarget.Notebook(node.ref)
        Kind.Loose, Kind.Page, Kind.Ghost -> MapTarget.Page(node.ref)
        Kind.EmptyGroup -> MapTarget.Group(node.ref)
    }
    hitGroupHandle(wx, wy)?.let { return MapTarget.Group(it.id) }
    hitFolderLabel(wx, wy)?.let { return MapTarget.Folder(it.id) }
    return MapTarget.Empty(wx, wy)
}

private fun Modifier.mapWheel(map: MapState): Modifier = pointerInput(map) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            if (e.type == PointerEventType.Scroll) {
                val ch = e.changes.firstOrNull() ?: continue
                val dy = ch.scrollDelta.y
                if (dy != 0f) {
                    map.zoomAtSmooth(ch.position.x, ch.position.y, if (dy > 0) 0.85f else 1f / 0.85f)
                    ch.consume()
                }
            }
        }
    }
}

private fun Modifier.mapGestures(map: MapState, rootPos: () -> Offset, latest: () -> MapActions?): Modifier = pointerInput(map) {
    awaitEachGesture {
        val actions = latest() ?: return@awaitEachGesture
        val down = awaitFirstDown(requireUnconsumed = false)
        val (wx, wy) = map.toWorld(down.position.x, down.position.y)
        val node = map.hitNode(wx, wy)
        val group = if (node == null) map.hitGroupHandle(wx, wy) else null
        val folder = if (node == null && group == null) map.hitFolderLabel(wx, wy) else null
        val slop = viewConfiguration.touchSlop
        // A page tile grabbed near its edge (tiles shown, not squares) drags out a link instead of moving.
        val edgeGrab = node != null && (node.kind == Kind.Page || node.kind == Kind.Loose) && map.morph > 0.5f && run {
            val band = max(min(node.w, node.h) * 0.16f, 14f / map.cam.k).coerceAtMost(min(node.w, node.h) * 0.3f)
            kotlin.math.abs(wx - node.x) > node.w / 2 - band || kotlin.math.abs(wy - node.y) > node.h / 2 - band
        }

        // Middle mouse button: pans, wherever it's pressed (over a tile too).
        if (down.type == PointerType.Mouse && isMiddlePress(currentEvent)) {
            down.consume()
            panAndZoom(map)
            return@awaitEachGesture
        }

        // Right mouse button: swallowed here; Modifier.onRightClick opens the menu on release.
        if (down.type != PointerType.Touch && down.type != PointerType.Stylus && isSecondaryPress(currentEvent)) {
            down.consume()
            while (true) {
                val e = awaitPointerEvent()
                e.changes.forEach { it.consume() }
                if (e.changes.none { it.pressed }) break
            }
            return@awaitEachGesture
        }

        // 1 = released (tap), 2 = moved, 3 = second finger; null = held still (long press)
        val outcome: Int? = withTimeoutOrNull(520L) {
            var r = 0
            while (r == 0) {
                val e = awaitPointerEvent()
                val ch = e.changes.firstOrNull { it.id == down.id }
                r = when {
                    e.changes.count { it.pressed } > 1 -> 3
                    ch == null || !ch.pressed -> 1
                    (ch.position - down.position).getDistance() > slop -> 2
                    else -> 0
                }
            }
            r
        }

        val mouse = down.type == PointerType.Mouse

        /** Opens what was clicked: a notebook (with the badge morph), a page (zooming out of its tile), or renames a group or folder. */
        fun openTarget() {
            when {
                node != null -> when (node.kind) {
                    Kind.Notebook -> {
                        // Entering morphs this tile into the notebook badge (bottom left).
                        val (sx, sy) = map.toScreen(node.x - node.w / 2, node.y - node.h / 2)
                        val o = rootPos() + Offset(sx, sy)
                        AppGraph.state.nbMorph = node.ref to Rect(o, Size(node.w * map.cam.k, node.h * map.cam.k))
                        actions.enterNotebook(node.ref)
                    }
                    Kind.Loose, Kind.Page, Kind.Ghost -> {
                        // The page view zooms out of this tile (and back into it on the way back).
                        val (sx, sy) = map.toScreen(node.x, node.y)
                        AppGraph.state.zoomFrom = node.ref to (rootPos() + Offset(sx, sy))
                        actions.openPage(node.ref)
                    }
                    Kind.EmptyGroup -> actions.renameGroup(node.ref)
                }
                group != null -> actions.renameGroup(group.id)
                folder != null -> actions.renameFolder(folder.id)
            }
        }

        when (outcome) {
            null -> when {
                // Mouse: click and hold moves the tile (or group), or drags a link from its edge; on empty space it pans.
                mouse && edgeGrab -> dragLink(map, node!!, down.id, actions.link)
                mouse && node != null && node.kind != Kind.EmptyGroup -> {
                    map.selected = node.ref
                    dragNode(map, node, down.id, wx - node.x, wy - node.y)
                }
                mouse && group != null -> dragGroup(map, group.id, down.id, down.position)
                mouse -> panAndZoom(map)
                else -> {
                    // Touch and pen: long press opens the menu.
                    when {
                        node != null -> when (node.kind) {
                            Kind.Notebook -> actions.menu(MapTarget.Notebook(node.ref), down.position)
                            Kind.Loose, Kind.Page, Kind.Ghost -> actions.menu(MapTarget.Page(node.ref), down.position)
                            Kind.EmptyGroup -> actions.menu(MapTarget.Group(node.ref), down.position)
                        }
                        group != null -> actions.menu(MapTarget.Group(group.id), down.position)
                        folder != null -> actions.menu(MapTarget.Folder(folder.id), down.position)
                    }
                    // swallow the rest of this press
                    while (true) {
                        val e = awaitPointerEvent()
                        e.changes.forEach { it.consume() }
                        if (e.changes.none { it.pressed }) break
                    }
                }
            }
            1 -> if (map.linkFrom != null) {
                // "Link to…": a tap on another page links it; a tap anywhere else cancels.
                val from = map.linkFrom
                map.linkFrom = null
                map.tick++
                if (node != null && (node.kind == Kind.Page || node.kind == Kind.Loose) && node.ref != from && from != null) actions.link(from, node.ref)
            } else if (!mouse) openTarget() else {
                // Mouse: a single click selects, a double click opens.
                val key = node?.ref ?: group?.id?.let { "g:$it" } ?: folder?.id?.let { "f:$it" }
                val now = currentEvent.changes.firstOrNull()?.uptimeMillis ?: down.uptimeMillis
                val double = key != null && key == map.lastClickKey && now - map.lastClickAt <= viewConfiguration.doubleTapTimeoutMillis
                map.selected = node?.takeIf { it.kind != Kind.EmptyGroup }?.ref
                if (double) {
                    map.lastClickKey = null
                    openTarget()
                } else {
                    map.lastClickKey = key
                    map.lastClickAt = now
                }
            }
            2 -> when {
                edgeGrab -> dragLink(map, node!!, down.id, actions.link)
                node != null && node.kind != Kind.EmptyGroup -> {
                    if (mouse) map.selected = node.ref
                    dragNode(map, node, down.id, wx - node.x, wy - node.y)
                }
                group != null -> dragGroup(map, group.id, down.id, down.position)
                else -> panAndZoom(map)
            }
            3 -> panAndZoom(map)
        }
    }
}

/** Moves [node] with the pointer until it lifts; (gx, gy) = grab offset from the node centre. */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.dragNode(
    map: MapState, node: Node, id: androidx.compose.ui.input.pointer.PointerId, gx: Float, gy: Float,
) {
    map.startDrag(node)
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == id }
        if (ch == null || !ch.pressed) break
        val (px, py) = map.toWorld(ch.position.x, ch.position.y)
        map.dragScreenX = ch.position.x
        map.dragTo(node, px - gx, py - gy)
        ch.consume()
    }
    map.endDrag(node)
}

/**
 * Where the line from the centre of tile [n] towards (x, y) leaves the tile: link lines aim at tile
 * centres but stop at the tile edges, so none shows through a tile.
 */
private fun corner(n: Node, x: Float, y: Float): Offset {
    val dx = x - n.x
    val dy = y - n.y
    val tx = if (dx != 0f) (n.w / 2) / kotlin.math.abs(dx) else Float.MAX_VALUE
    val ty = if (dy != 0f) (n.h / 2) / kotlin.math.abs(dy) else Float.MAX_VALUE
    val t = min(min(tx, ty), 1f)
    return Offset(n.x + dx * t, n.y + dy * t)
}

/** Link line ends for two tiles: the centre-to-centre line, trimmed to each tile's edge. */
private fun corners(a: Node, b: Node): Pair<Offset, Offset> = corner(a, b.x, b.y) to corner(b, a.x, a.y)

/** Draws a link line from [from] to the pointer; released over another page tile, links the two. */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.dragLink(
    map: MapState, from: Node, id: androidx.compose.ui.input.pointer.PointerId, link: (String, String) -> Unit,
) {
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == id }
        if (ch == null || !ch.pressed) break
        val (px, py) = map.toWorld(ch.position.x, ch.position.y)
        map.linkLine = from to (px to py)
        map.linkHover = map.hitNode(px, py)?.takeIf { it !== from && (it.kind == Kind.Page || it.kind == Kind.Loose) }
        map.tick++
        ch.consume()
    }
    val target = map.linkHover
    map.linkLine = null
    map.linkHover = null
    map.tick++
    if (target != null) link(from.ref, target.ref)
}

/** Moves a group's rectangle and pages with the pointer until it lifts. */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.dragGroup(
    map: MapState, groupId: String, id: androidx.compose.ui.input.pointer.PointerId, start: Offset,
) {
    map.startGroupDrag(groupId)
    var last = start
    while (true) {
        val e = awaitPointerEvent()
        val ch = e.changes.firstOrNull { it.id == id }
        if (ch == null || !ch.pressed) break
        val d = ch.position - last
        last = ch.position
        map.moveGroup(groupId, d.x / map.cam.k, d.y / map.cam.k)
        ch.consume()
    }
    map.endGroupDrag(groupId)
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.panAndZoom(map: MapState) {
    while (true) {
        val e = awaitPointerEvent()
        val pressed = e.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        if (pressed.size >= 2) {
            val zoom = e.calculateZoom()
            val pan = e.calculatePan()
            val c = e.calculateCentroid(useCurrent = true)
            if (zoom != 1f && c != Offset.Unspecified) map.zoomAt(c.x, c.y, zoom)
            map.panBy(pan.x, pan.y)
        } else {
            val ch = pressed[0]
            val d = ch.position - ch.previousPosition
            map.panBy(d.x, d.y)
        }
        e.changes.forEach { it.consume() }
    }
}

// ------------------------------------------------------------------ drawing

/** Text drawing in world units. Font sizes are converted so text scales with the map. */
private class Ink(val tm: TextMeasurer, val font: FontFamily)

/** Draws text at (x, y), up to [lines] lines wrapped within [maxW]. Returns the height used. */
private fun DrawScope.text(
    ink: Ink, s: String, x: Float, y: Float, size: Float,
    weight: FontWeight = FontWeight.Normal, color: Color = Sg.ink, maxW: Float = 400f,
    alignRight: Boolean = false, center: Boolean = false, alpha: Float = 1f, lines: Int = 1,
): Float {
    if (s.isEmpty() || alpha <= 0.01f) return 0f
    val style = TextStyle(fontFamily = ink.font, fontSize = (size / density / fontScale).sp, fontWeight = weight, color = color)
    val r = ink.tm.measure(
        s, style, overflow = TextOverflow.Ellipsis, softWrap = lines > 1, maxLines = lines,
        constraints = Constraints(maxWidth = maxW.toInt().coerceAtLeast(1)),
    )
    val left = when {
        alignRight -> x - r.size.width
        center -> x - r.size.width / 2f
        else -> x
    }
    drawText(r, topLeft = Offset(left, y), alpha = alpha)
    return r.size.height.toFloat()
}

private val DASH = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))
private val DASH_FINE = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
private val GHOST_LINE_SOFT = Color(0xFF9A9A9A)

/** Ghost tiles' dashed outline and text: darker on e-ink. */
private val GHOST_LINE: Color get() = if (Sg.eInk) Color(0xFF444444) else GHOST_LINE_SOFT
private val LINK = Color(0xFF8A8A8A)

private fun DrawScope.drawMap(map: MapState, d: MapData, ink: Ink, showLinks: Boolean) {
    val c = map.cam
    val k = c.k
    val hair = 1.5f / k // a line 1.5 px wide on screen
    val showLabels = map.level >= 1
    withTransform({
        translate(c.tx, c.ty)
        scale(k, k, Offset.Zero)
    }) {
        // folders (library)
        for (f in map.folders) {
            val drop = map.dropTarget == "folder:${f.id}"
            drawCircle(if (drop) Sg.acc else Sg.ink, f.r, Offset(f.cx, f.cy), style = Stroke(width = if (drop) 4f / k else 2f / k, pathEffect = DASH))
            if (showLabels) text(ink, f.name.uppercase(), f.cx, f.cy - f.r - 30f, 17f, FontWeight.Bold, if (drop) Sg.acc else Sg.ink, 320f, center = true)
        }
        // groups (notebook view)
        for (g in map.groups) {
            val drop = map.dropTarget == "group:${g.id}"
            val fadedG = map.searching && !map.groupMatched(g.id)
            val col = parseHex(g.colour) ?: Sg.ink
            drawRect(
                if (drop) Sg.acc else Sg.ink, Offset(g.l, g.t), Size(g.r - g.l, g.b - g.t),
                alpha = if (fadedG) 0.25f else 1f, style = Stroke(width = if (drop) 4f / k else 2f / k, pathEffect = DASH),
            )
            if (showLabels) {
                drawRect(col, Offset(g.l, g.t - 26f), Size(14f, 14f), alpha = if (fadedG) 0.25f else 1f)
                text(ink, g.name, g.l + 22f, g.t - 31f, 17f, FontWeight.Bold, if (drop) Sg.acc else Sg.ink, 300f, alpha = if (fadedG) 0.25f else 1f)
            }
            if (g.members == 0 && map.morph > 0.5f) {
                text(ink, "Drag pages here", (g.l + g.r) / 2, (g.t + g.b) / 2 - 8f, 12f, color = Sg.mute, center = true, maxW = g.r - g.l - 10f)
            }
        }

        // links
        if (showLinks) {
            if (map.scene == null) {
                val drawn = HashSet<String>()
                for (l in d.links) {
                    val a = d.pageById[l.pageA] ?: continue
                    val b = d.pageById[l.pageB] ?: continue
                    val ka = a.notebookId?.let { "nb:$it" } ?: "lp:${a.id}"
                    val kb = b.notebookId?.let { "nb:$it" } ?: "lp:${b.id}"
                    if (ka == kb) continue
                    val key = if (ka < kb) "$ka|$kb" else "$kb|$ka"
                    if (!drawn.add(key)) continue
                    val p = map.nodes[ka] ?: continue
                    val q = map.nodes[kb] ?: continue
                    val (pa, qa) = corners(p, q)
                    drawLine(LINK, pa, qa, hair, pathEffect = DASH_FINE)
                }
            } else {
                for (l in d.links) {
                    val p = map.nodes["pg:${l.pageA}"] ?: continue
                    val q = map.nodes["pg:${l.pageB}"] ?: continue
                    val (pa, qa) = corners(p, q)
                    drawLine(LINK, pa, qa, hair * 1.3f)
                }
            }
        }
        if (showLinks) for (n in map.nodes.values) if (n.kind == Kind.Ghost) {
            val a = map.nodes[n.anchor ?: ""] ?: continue
            val (na, aa) = corners(n, a)
            drawLine(GHOST_LINE, na, aa, hair, pathEffect = DASH_FINE)
        }

        // a link being dragged from a tile's edge
        map.linkLine?.let { (n, p) ->
            val hover = map.linkHover
            val (start, end) = if (hover != null) corners(n, hover) else corner(n, p.first, p.second) to Offset(p.first, p.second)
            drawLine(Sg.acc, start, end, 3f / k)
            drawCircle(Sg.acc, 7f / k, end)
        }

        // nodes (the one being dragged goes on top)
        val dragged = map.dragging
        for (n in map.nodes.values) if (n !== dragged && (showLinks || n.kind != Kind.Ghost)) {
            if (map.drift) {
                val o = driftOffset(n, map.driftClock)
                translate(o.x, o.y) { drawNode(map, d, n, ink, showLabels) }
            } else drawNode(map, d, n, ink, showLabels)
        }
        if (dragged != null) drawNode(map, d, dragged, ink, showLabels)

        // docking hint above the target
        map.dropTarget?.let { t ->
            val (key, label) = when {
                t.startsWith("docknb:") -> map.nodes["nb:${t.removePrefix("docknb:")}"].let { tn ->
                    "nb:${t.removePrefix("docknb:")}" to (if (tn?.cluster != null) "Join folder ${d.folderById[tn.cluster ?: ""]?.name ?: ""}" else "+ New folder")
                }
                t.startsWith("dockpg:") -> map.nodes["pg:${t.removePrefix("dockpg:")}"].let { tn ->
                    "pg:${t.removePrefix("dockpg:")}" to (if (tn?.cluster != null) "Join group ${d.groupById[tn.cluster ?: ""]?.name ?: ""}" else "+ New group")
                }
                else -> null to ""
            }
            val tn = key?.let { map.nodes[it] }
            if (tn != null) {
                val ly = tn.y - tn.h / 2 - 40f / k
                drawRect(Sg.acc, Offset(tn.x - 4f / k, ly - 4f / k), Size(220f / k, 30f / k))
                text(ink, label, tn.x + 4f / k, ly, 15f / k, FontWeight.Bold, Color.White, 210f / k)
            }
        }

        // linking: the page it starts from and the page it would dock to
        for (key in listOfNotNull(map.linkFrom?.let { lf -> map.nodes.values.firstOrNull { it.ref == lf && it.kind != Kind.Ghost }?.key }, map.linkLine?.first?.key, map.linkHover?.key)) {
            map.nodes[key]?.let { n ->
                val p = 8f
                drawRect(Sg.acc, Offset(n.x - n.w / 2 - p, n.y - n.h / 2 - p), Size(n.w + 2 * p, n.h + 2 * p), style = Stroke(4f / k))
            }
        }

        // flash after search / focus
        map.flashKey?.let { key ->
            map.nodes[key]?.let { n ->
                val p = 10f
                drawRect(Sg.acc, Offset(n.x - n.w / 2 - p, n.y - n.h / 2 - p), Size(n.w + 2 * p, n.h + 2 * p), style = Stroke(4f / k))
            }
        }
    }
}

/**
 * A name beside a zoomed-out square, as in the prototype: 13 px bold on screen whatever the zoom,
 * on a paper-coloured backing so it reads over links and dots. (x, cy) = left edge, vertical centre.
 */
private fun DrawScope.label(ink: Ink, s: String, x: Float, cy: Float, k: Float, alpha: Float) {
    val size = 13f / k
    val style = TextStyle(fontFamily = ink.font, fontSize = (size / density / fontScale).sp, fontWeight = FontWeight.Bold, color = Sg.ink)
    val r = ink.tm.measure(s, style, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (240f / k).toInt().coerceAtLeast(1)))
    val pad = 3f / k
    val top = cy - r.size.height / 2f
    drawRect(Sg.canvas, Offset(x - pad, top), Size(r.size.width + 2 * pad, r.size.height.toFloat()), alpha = alpha * 0.85f)
    drawText(r, topLeft = Offset(x, top), alpha = alpha)
}

/** Height [s] would take, drawn as in [text]. */
private fun DrawScope.textH(ink: Ink, s: String, size: Float, weight: FontWeight = FontWeight.Normal, maxW: Float = 400f, lines: Int = 1): Float {
    if (s.isEmpty()) return 0f
    val style = TextStyle(fontFamily = ink.font, fontSize = (size / density / fontScale).sp, fontWeight = weight)
    return ink.tm.measure(
        s, style, overflow = TextOverflow.Ellipsis, softWrap = lines > 1, maxLines = lines,
        constraints = Constraints(maxWidth = maxW.toInt().coerceAtLeast(1)),
    ).size.height.toFloat()
}

/**
 * Nodes morph as in the prototype: zoomed out, a tile is a small colour square with its name beside
 * it; zooming in grows the tile around the square, the square slides into the tile's top-right corner,
 * the name fades out and the tile's contents fade in at the end.
 */
private fun DrawScope.drawNode(map: MapState, d: MapData, n: Node, ink: Ink, showLabels: Boolean) {
    val a = if (map.faded(n)) 0.18f else 1f
    val l = n.x - n.w / 2
    val t = n.y - n.h / 2
    val k = map.cam.k
    val m = map.morphE
    val inner = ((m - 0.8f) / 0.2f).coerceIn(0f, 1f) * a // contents: the last fifth of the morph
    val labelA = (1f - m * 3f).coerceIn(0f, 1f) * a       // names beside squares: gone a third of the way in
    val bgA = (m * 6f).coerceIn(0f, 1f) * a

    /** The colour square: from the whole node (zoomed out) to [fin] wide in the top-right corner of a [full] tile. */
    fun square(col: Color, full: Float, fin: Float, inset: Float, s0: Float, outline: Boolean) {
        val sz = s0 + (fin - s0) * m
        val cx = n.x + (full / 2 - inset - fin / 2) * m
        val cy = n.y + (-full / 2 + inset + fin / 2) * m
        drawRect(col, Offset(cx - sz / 2, cy - sz / 2), Size(sz, sz), alpha = a)
        // Outlined only as a square on the map; on the tile itself the colour marker has no border.
        if (outline && m < 0.5f) drawRect(Sg.ink, Offset(cx - sz / 2, cy - sz / 2), Size(sz, sz), alpha = a * (1f - m * 2f), style = Stroke(1.5f / k))
    }

    // Mouse selection: an orange frame just outside the tile or square.
    if (map.selected == n.ref && n.kind != Kind.EmptyGroup) {
        val g = 5f / k
        drawRect(Sg.acc, Offset(l - g, t - g), Size(n.w + 2 * g, n.h + 2 * g), alpha = a, style = Stroke(2.5f / k))
    }

    when (n.kind) {
        Kind.Notebook -> {
            val nb = d.nbById[n.ref] ?: return
            val col = parseHex(nb.colour) ?: Sg.mute
            val drop = map.dropTarget == "nb:${nb.id}" || map.dropTarget == "docknb:${nb.id}"
            val f = NOTEBOOK_TILE / 230f
            if (m > 0.02f) {
                drawRect(Sg.notebookTile, Offset(l, t), Size(n.w, n.h), alpha = bgA)
                drawRect(if (drop) Sg.acc else Sg.ink, Offset(l, t), Size(n.w, n.h), alpha = bgA, style = Stroke(if (drop) 5f / k else 3.5f / k))
            }
            val s0 = if (m > 0.02f) 44f else n.w
            square(col, NOTEBOOK_TILE, 26f * f, 14f * f, s0, outline = true)
            if (m <= 0.02f && drop) drawRect(Sg.acc, Offset(l, t), Size(n.w, n.h), alpha = a, style = Stroke(5f / k))
            if (showLabels && labelA > 0f) label(ink, nb.name, n.x + n.w / 2 + 7f / k, n.y, k, labelA)
            if (inner > 0f) notebookTile(ink, d, nb, l, t, n.w, f, inner, map.unlocked)
        }
        Kind.Loose, Kind.Page -> {
            val p = d.pageById[n.ref] ?: return
            val col = if (n.kind == Kind.Loose) Sg.ink else (d.nbById[p.notebookId ?: ""]?.colour?.let { parseHex(it) } ?: Sg.ink)
            val dock = map.dropTarget == "dockpg:${p.id}"
            val full = if (map.compact) COMPACT_PAGE_TILE else PAGE_TILE
            val f = full / 220f
            if (m > 0.02f) {
                drawRect(Sg.pageTile, Offset(l, t), Size(n.w, n.h), alpha = bgA)
                drawRect(if (dock) Sg.acc else Sg.pageTileLine, Offset(l, t), Size(n.w, n.h), alpha = bgA, style = Stroke(if (dock) 3f / k else Sg.pageTileLineWidth / k))
            }
            val s0 = if (m > 0.02f) (if (n.kind == Kind.Loose) 18f else 24f) else n.w
            square(col, full, max(16f, 26f * f), 14f * f, s0, outline = false)
            if (showLabels && labelA > 0f) label(ink, p.title.ifBlank { "Untitled" }, n.x + n.w / 2 + 7f / k, n.y, k, labelA)
            if (inner > 0f) {
                if (map.compact) compactPageTile(ink, p, d.ids[p.id] ?: "", l, t, n.w, inner, map.isPrivate(p), map.isLocked(p))
                else pageTile(ink, p, d.ids[p.id] ?: "", l, t, n.w, f, inner, map.isPrivate(p), map.isLocked(p))
            }
        }
        Kind.Ghost -> {
            // A linked page in another notebook, or in another constellation (labelled with its code).
            val p = d.pageById[n.ref]
            val f = if (p == null) d.foreign[n.ref] ?: return else null
            val idLabel = p?.let { d.ids[it.id] ?: "" } ?: f?.label ?: ""
            val title = p?.title?.ifBlank { "Untitled" } ?: f?.let { if (it.locked) "Private" else it.title.ifBlank { "Untitled" } } ?: ""
            if (m <= 0.02f) {
                drawRect(GHOST_LINE, Offset(l, t), Size(n.w, n.h), alpha = a)
            } else {
                drawRect(Sg.soft, Offset(l, t), Size(n.w, n.h), alpha = bgA)
                drawRect(GHOST_LINE, Offset(l, t), Size(n.w, n.h), alpha = bgA, style = Stroke(1.5f / k, pathEffect = DASH_FINE))
                if (f != null) {
                    // The other constellation's code in a small box, top right.
                    val bw = 40f
                    drawRect(GHOST_LINE, Offset(l + n.w - bw - 8f, t + 8f), Size(bw, 18f), alpha = inner, style = Stroke(1.2f / k))
                    text(ink, f.code, l + n.w - bw / 2 - 8f, t + 11f, 10f, FontWeight.Bold, GHOST_LINE, maxW = bw, center = true, alpha = inner)
                }
                text(ink, if (f != null) f.displayId.ifBlank { f.code } else idLabel, l + 10f, t + 10f, 11f, color = GHOST_LINE, maxW = n.w - (if (f != null) 64f else 20f), alpha = inner)
                text(ink, title, l + 10f, t + 30f, 13f, FontWeight.Medium, Sg.mute, n.w - 20f, alpha = inner, lines = 4)
            }
        }
        Kind.EmptyGroup -> Unit // drawn as its group rectangle
    }
}

/**
 * Notebook tile, after the prototype but inverted (white on black): code box top left, page count and date right-aligned under the
 * colour square, description below, name and subheading along the bottom.
 */
private fun DrawScope.notebookTile(
    ink: Ink, d: MapData, nb: app.signotes.data.NotebookEntity, l: Float, t: Float, w: Float, f: Float, a: Float, unlocked: Boolean,
) {
    val r = l + w
    val b = t + w
    val pad = 14f * f
    val pages = d.pagesIn(nb.id)
    val last = pages.maxOfOrNull { it.updatedAt } ?: nb.updatedAt
    val box = 66f * f
    drawRect(Sg.notebookInk, Offset(l + pad, t + pad), Size(box, box), alpha = a, style = Stroke(1.5f * f))
    val codeSize = (if (nb.code.length > 2) 24f else 30f) * f
    val codeH = textH(ink, nb.code, codeSize, FontWeight.Bold, box)
    text(ink, nb.code, l + pad + box / 2, t + pad + (box - codeH) / 2, codeSize, FontWeight.Bold, Sg.notebookInk, maxW = box, center = true, alpha = a)
    if (nb.isPrivate) lockGlyph(l + pad + box + 10f * f, t + pad + 2f, 18f * f, Sg.notebookInk, !unlocked, a)
    text(ink, "${pages.size.toString().padStart(2, '0')} page${if (pages.size == 1) "" else "s"}", r - pad, t + 45f * f, 11f * f, color = Sg.notebookMute, alignRight = true, alpha = a)
    text(ink, dotDate(last), r - pad, t + 60f * f, 18f * f, color = Sg.notebookMute, alignRight = true, alpha = a)

    // Bottom up: subheading, then the name (up to two lines); the description fills the space between.
    val inner = w - 2 * pad
    var bottom = b - pad
    if (nb.subheading.isNotBlank()) {
        val h = textH(ink, nb.subheading, 11.5f * f, maxW = inner)
        bottom -= h
        text(ink, nb.subheading, l + pad, bottom, 11.5f * f, color = Sg.notebookMute, maxW = inner, alpha = a)
        bottom -= 3f * f
    }
    val nameH = textH(ink, nb.name, 22f * f, FontWeight.Bold, inner, lines = 2)
    bottom -= nameH
    text(ink, nb.name, l + pad, bottom, 22f * f, FontWeight.Bold, Sg.notebookInk, maxW = inner, alpha = a, lines = 2)
    val descTop = t + pad + box + 10f * f
    if (nb.description.isNotBlank()) {
        val lineH = textH(ink, "Ag", 11.5f * f)
        val room = ((bottom - 6f * f - descTop) / lineH).toInt()
        if (room >= 1) text(ink, nb.description, l + pad, descTop, 11.5f * f, color = Sg.notebookDesc, maxW = inner, alpha = a, lines = room.coerceAtMost(4))
    }
}

/**
 * Page tile, after the prototype: colour square top right with the page ID and a large date
 * right-aligned beneath it, then the bold title and the subheading on the left.
 */
private fun DrawScope.pageTile(
    ink: Ink, p: PageEntity, pid: String, l: Float, t: Float, w: Float, f: Float, a: Float,
    priv: Boolean = false, locked: Boolean = false,
) {
    val r = l + w
    val b = t + w
    // Same proportions as the notebook tile (laid out on a 230 square), so ID and date line up in size.
    val u = w / 230f
    val pad = 14f * u
    val inner = w - 2 * pad
    text(ink, pid, r - pad, t + 45f * u, 11f * u, color = Sg.pageTileMute, maxW = inner, alignRight = true, alpha = a)
    text(ink, dotDate(p.pageDate), r - pad, t + 60f * u, 18f * u, color = Sg.pageTileMute, maxW = inner, alignRight = true, alpha = a)
    var y = t + 100f * u
    y += text(ink, p.title.ifBlank { "Untitled" }, l + pad, y, 20.5f * f, FontWeight.Bold, Sg.pageTileInk, maxW = inner, alpha = a, lines = 2) + 4f * f
    // Locked private pages show the title only.
    val sub = if (locked) "Private page" else p.subheading
    if (sub.isNotBlank() && y < b - pad - 8f) {
        val lineH = textH(ink, "Ag", 11.5f * f)
        val room = ((b - pad - y) / lineH).toInt().coerceIn(1, 3)
        text(ink, sub, l + pad, y, 11.5f * f, color = Sg.pageTileMute, maxW = inner - (if (priv) 22f else 0f), alpha = a, lines = room)
    }
    if (priv) lockGlyph(r - pad - 16f, b - pad - 16f, 16f, Sg.pageTileInk, locked, a)
}

/** Compact page tile: the same parts as [pageTile], smaller, so it still shows ID, date and subheading. */
private fun DrawScope.compactPageTile(
    ink: Ink, p: PageEntity, pid: String, l: Float, t: Float, w: Float, a: Float,
    priv: Boolean = false, locked: Boolean = false,
) {
    val r = l + w
    val b = t + w
    val pad = 9f
    val inner = w - 2 * pad
    // Same proportions as the notebook tile where legible: date 18/230 of the width (min 10).
    text(ink, pid, r - pad, t + 28f, 8.5f, color = Sg.pageTileMute, maxW = inner, alignRight = true, alpha = a)
    text(ink, dotDate(p.pageDate), r - pad, t + 39f, max(10f, w * 18f / 230f), color = Sg.pageTileMute, maxW = inner, alignRight = true, alpha = a)
    var y = t + 58f
    y += text(ink, p.title.ifBlank { "Untitled" }, l + pad, y, 12.5f, FontWeight.Bold, Sg.pageTileInk, maxW = inner, alpha = a, lines = 2) + 2f
    val sub = if (locked) "Private page" else p.subheading
    if (sub.isNotBlank() && y < b - pad - 6f) text(ink, sub, l + pad, y, 9.5f, color = Sg.pageTileMute, maxW = inner - (if (priv) 14f else 0f), alpha = a)
    if (priv) lockGlyph(r - pad - 11f, b - pad - 11f, 11f, Sg.pageTileInk, locked, a)
}

/** Drift: a slow wander of up to 4 world units, different for each tile. */
private fun driftOffset(n: Node, clock: Float): Offset {
    val h = n.key.hashCode()
    val p1 = (h and 1023) / 1023f * 6.2832f
    val p2 = ((h ushr 10) and 1023) / 1023f * 6.2832f
    return Offset(sin(clock * 0.55f + p1) * 4f, cos(clock * 0.43f + p2) * 4f)
}

@Suppress("unused")
private fun clamp01(v: Float) = max(0f, min(1f, v))
