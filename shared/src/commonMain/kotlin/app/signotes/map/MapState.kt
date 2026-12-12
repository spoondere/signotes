package app.signotes.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.signotes.data.FolderEntity
import app.signotes.data.GroupEntity
import app.signotes.data.LinkEntity
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.platform.Platform
import app.signotes.state.AppState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/** Tile sizes (world units, square) once the map is zoomed in far enough to show tiles. */
const val NOTEBOOK_TILE = 240f
const val PAGE_TILE = 200f
const val COMPACT_PAGE_TILE = 120f
const val GHOST_TILE = 110f

enum class Kind { Notebook, Loose, Page, Ghost, EmptyGroup }

enum class SearchScope(val label: String) { All("All"), Notebooks("Notebooks"), Groups("Groups"), Pages("Pages") }

/** One thing on the map. Positions and sizes are in world units; (x, y) is the centre. */
class Node(val key: String, val kind: Kind, val ref: String, var x: Float, var y: Float) {
    var vx = 0f
    var vy = 0f
    var fixed = false
    var w = 0f
    var h = 0f
    /** Library: the notebook's folder. Notebook view: the page's group. */
    var cluster: String? = null
    /** Ghost tiles: key of the page node they hang off. */
    var anchor: String? = null
    var seen = true

    fun contains(px: Float, py: Float, pad: Float = 0f) =
        px >= x - w / 2 - pad && px <= x + w / 2 + pad && py >= y - h / 2 - pad && py <= y + h / 2 + pad
}

class Cam(var tx: Float = 0f, var ty: Float = 0f, var k: Float = 0.7f, var fitted: Boolean = false)

class FolderShape(val id: String, val name: String, val cx: Float, val cy: Float, val r: Float)

class GroupShape(val id: String, val name: String, val colour: String, val l: Float, val t: Float, val r: Float, val b: Float, val members: Int) {
    /** The name label sits above the top-left corner. */
    fun labelHit(px: Float, py: Float, labelW: Float) = px >= l && px <= l + labelW && py >= t - 34f && py <= t
    fun inside(px: Float, py: Float) = px in l..r && py in t..b
    fun onBorder(px: Float, py: Float, tol: Float) =
        inside(px, py) && (px - l < tol || r - px < tol || py - t < tol || b - py < tol)
}

/** Everything the map needs from the database, in one snapshot. */
class MapData(
    val notebooks: List<NotebookEntity>,
    val pages: List<PageEntity>,
    val groups: List<GroupEntity>,
    val folders: List<FolderEntity>,
    val links: List<LinkEntity>,
    val ids: Map<String, String>,
    /** Linked pages in other constellations (ghost tiles). */
    val foreign: Map<String, AppState.ForeignPage> = emptyMap(),
) {
    val nbById = notebooks.associateBy { it.id }
    val pageById = pages.associateBy { it.id }
    val folderById = folders.associateBy { it.id }
    val groupById = groups.associateBy { it.id }
    fun pagesIn(nb: String?) = pages.filter { p -> (p.notebookId?.takeIf { nbById.containsKey(it) }) == nb }
}

/**
 * Layout, camera and zoom state for the map. Not a composable: the map screen and the landing
 * background both draw from the same instance, so they show the same layout.
 *
 * Zoom works in discrete levels with hysteresis (dots → squares with names → tiles), and the
 * change between squares and tiles is animated, so the map never sits half-way between two looks.
 */
class MapState(private val app: AppState) {
    val nodes = LinkedHashMap<String, Node>()
    var data: MapData? = null
        private set
    /** Notebook the map is inside, or null for the library. */
    var scene: String? = null
        private set

    /** Bumped every frame something changed; the canvas reads it to redraw. */
    var tick by mutableIntStateOf(0)
    /** Bumped to (re)start the frame loop. */
    var wake by mutableIntStateOf(0)

    /**
     * Drift (Settings → Map drift): tiles float a few units around their place, drawn only, so
     * layout, hit-testing and saved positions don't change. Off: the map is still once it settles.
     */
    var drift = false
        set(v) {
            if (field != v) { field = v; wake++; tick++ }
        }

    /** Seconds of drift animation so far. */
    var driftClock = 0f
        private set

    private val cams = HashMap<String, Cam>()
    val cam: Cam get() = cams.getOrPut(scene ?: LIB) { Cam() }

    /** Cameras of the constellations not on screen, so switching back returns to the same view. */
    private val savedCams = HashMap<String, HashMap<String, Cam>>()

    /**
     * Switching constellation: saves this one's positions (call before the library changes), keeps its
     * cameras, and starts empty so the next data is laid out and fitted (or shown where it was left).
     */
    fun switchConstellation(from: String, to: String) {
        saveNow()
        savedCams[from] = HashMap(cams)
        cams.clear()
        savedCams.remove(to)?.let { cams.putAll(it) }
        nodes.clear()
        folders = emptyList(); groups = emptyList()
        data = null
        scene = SWITCHING
        query = ""
        matchKeys = null
        bump()
    }

    /** Forgets a constellation's cameras (it was unloaded or deleted). */
    fun forgetConstellation(id: String) { savedCams.remove(id) }

    var viewW = 1f
    var viewH = 1f

    var alpha = 1f
        private set
    /** 0 = dots, 1 = squares with names, 2 = tiles. */
    var level = 1
        private set
    /** 0 = squares, 1 = tiles; animated towards [morphTarget]. */
    var morph = 0f
        private set
    private var morphTarget = 0f
    var compact = false
        private set

    var folders: List<FolderShape> = emptyList()
        private set
    var groups: List<GroupShape> = emptyList()
        private set

    // search
    var query by mutableStateOf("")
    var searchScope by mutableStateOf(SearchScope.All)
    private var matchKeys: Set<String>? = null
    private var matchGroups: Set<String> = emptySet()

    // feedback
    var flashKey: String? = null
        private set
    private var flashUntil = 0L
    /** Set before switching scene; applied once the new scene's nodes exist. */
    var pendingFocus: String? = null
    var pendingGroup: String? = null
    var dragging: Node? = null
    var draggingGroup: String? = null
    var dropTarget: String? = null

    /** "Link to…": the page the link starts from; the next tap on another page links them. */
    var linkFrom by mutableStateOf<String?>(null)
    /** Dragging a link from a tile's edge: the tile it starts from and the pointer (world units). */
    var linkLine: Pair<Node, Pair<Float, Float>>? = null
    /** The page tile under the pointer while dragging a link (where it would dock). */
    var linkHover: Node? = null

    /** Mouse: the tile picked by a single click (its ref), outlined in orange. Double-click opens. */
    var selected by mutableStateOf<String?>(null)

    /** Mouse: the last click (target key and time), for double-click detection. */
    var lastClickKey: String? = null
    var lastClickAt = 0L

    /** Shelf: width (px) of the drop zone at the map's left edge; the shelf pane itself lies at x < 0. */
    var shelfZonePx = 0f
    /** Pointer x on screen while dragging, for the shelf zone. */
    var dragScreenX = Float.MAX_VALUE
    /** A notebook is being dragged on the library map (it could go on the shelf). */
    var shelfDrag by mutableStateOf(false)
        private set
    /** ...and it's over the shelf now. */
    var overShelf by mutableStateOf(false)
        private set

    private var lastFrame = 0L
    private var settledSaved = true
    private var camAnim: CamAnim? = null

    private class CamAnim(val from: Cam, val to: Cam, var t: Float = 0f)

    // ------------------------------------------------------------------ sync

    /** Rebuilds the node list for [newScene], keeping positions of nodes that still exist. */
    fun sync(d: MapData, newScene: String?, compactPages: Boolean, ghosts: Boolean = true) {
        val sceneChanged = newScene != scene
        ghostsOn = ghosts
        if (sceneChanged) {
            saveNow()
            nodes.clear()
            folders = emptyList(); groups = emptyList()
        }
        val before = signature()
        val compactChanged = compact != compactPages
        data = d
        scene = newScene
        compact = compactPages
        nodes.values.forEach { it.seen = false }

        if (newScene == null) {
            for (nb in d.notebooks) {
                val n = upsert("nb:${nb.id}", Kind.Notebook, nb.id, nb.mapX, nb.mapY)
                n.cluster = nb.folderId?.takeIf { d.folderById.containsKey(it) }
            }
            val loose = d.pagesIn(null)
            for (p in loose) upsert("lp:${p.id}", Kind.Loose, p.id, p.mapX, p.mapY).cluster = null
            // Loose pages linked into another constellation get a ghost tile too.
            val here = loose.map { it.id }.toSet()
            // (No ghost tiles while links are hidden.)
            if (ghosts) for (l in d.links) {
                val (inside, other) = when {
                    l.pageA in here && l.pageB !in d.pageById -> l.pageA to l.pageB
                    l.pageB in here && l.pageA !in d.pageById -> l.pageB to l.pageA
                    else -> continue
                }
                if (!d.foreign.containsKey(other)) continue
                upsert("gh:$other@$inside", Kind.Ghost, other, null, null).anchor = "lp:$inside"
            }
        } else {
            val pages = d.pagesIn(newScene)
            val validGroups = d.groups.filter { it.notebookId == newScene }.map { it.id }.toSet()
            for (p in pages) {
                upsert("pg:${p.id}", Kind.Page, p.id, p.mapX, p.mapY).cluster = p.groupId?.takeIf { it in validGroups }
            }
            val used = pages.mapNotNull { it.groupId }.toSet()
            for (g in validGroups) if (g !in used) upsert("eg:$g", Kind.EmptyGroup, g, null, null).cluster = g
            val here = pages.map { it.id }.toSet()
            if (ghosts) for (l in d.links) {
                val (inside, other) = when {
                    l.pageA in here && l.pageB !in here -> l.pageA to l.pageB
                    l.pageB in here && l.pageA !in here -> l.pageB to l.pageA
                    else -> continue
                }
                if (!d.pageById.containsKey(other) && !d.foreign.containsKey(other)) continue
                val g = upsert("gh:$other@$inside", Kind.Ghost, other, null, null)
                g.anchor = "pg:$inside"
            }
        }
        nodes.values.removeAll { !it.seen || (!ghosts && it.kind == Kind.Ghost) }
        resize()
        if (!cam.fitted) {
            if (nodes.isNotEmpty() && viewW > 1f) { prelayout(); fit(animate = false) }
        } else if (sceneChanged) {
            snapLevel()
        }
        shapes()
        updateSearch()
        pendingFocus?.let { key -> if (nodes.containsKey(key)) { pendingFocus = null; focus(key) } }
        pendingGroup?.let { gid -> if (groups.any { it.id == gid } || nodes.containsKey("eg:$gid")) { pendingGroup = null; focusGroup(gid) } }
        // Only restart the layout when something structural changed. Saving positions re-emits
        // the data, and reheating on that would loop forever.
        when {
            sceneChanged -> reheat(1f)
            compactChanged || signature() != before -> reheat(0.5f)
            else -> bump()
        }
    }

    /** Ghost tiles are shown (links on). While off, none are kept, drawn or hit. */
    var ghostsOn = true
        private set

    private fun signature(): String = nodes.values.joinToString("|") { "${it.key}:${it.cluster}" }

    /**
     * Where the next new notebook or page should appear (world units): set by "New … here" in the
     * right-click menu on empty space. Used once, for the next node of that kind, within a minute.
     */
    fun spawnNextAt(wx: Float, wy: Float, notebook: Boolean) {
        spawn = Spawn(wx, wy, if (notebook) "nb:" else "pg:", Platform.nowMillis())
    }

    private class Spawn(val x: Float, val y: Float, val prefix: String, val at: Long)
    private var spawn: Spawn? = null

    private fun upsert(key: String, kind: Kind, ref: String, sx: Float?, sy: Float?): Node {
        nodes[key]?.let { it.seen = true; return it }
        val sp = spawn?.takeIf { (key.startsWith(it.prefix) || (it.prefix == "pg:" && key.startsWith("lp:"))) && Platform.nowMillis() - it.at < 60_000 }
        if (sp != null) {
            spawn = null
            val n = Node(key, kind, ref, sp.x, sp.y)
            nodes[key] = n
            return n
        }
        val (cx, cy) = seedPoint(key)
        val n = Node(key, kind, ref, sx ?: cx, sy ?: cy)
        nodes[key] = n
        return n
    }

    /** New nodes start near related nodes (their folder, group or linked page) or near the middle. */
    private fun seedPoint(key: String): Pair<Float, Float> {
        val jitter = { Random.nextFloat() * 120f - 60f }
        val ref = nodes.values.lastOrNull()
        val cx = if (nodes.isEmpty()) 0f else nodes.values.map { it.x }.average().toFloat()
        val cy = if (nodes.isEmpty()) 0f else nodes.values.map { it.y }.average().toFloat()
        return if (key.startsWith("gh:") || key.startsWith("eg:")) {
            val maxX = nodes.values.maxOfOrNull { it.x + it.w / 2 } ?: 0f
            (maxX + 220f + jitter()) to (cy + jitter())
        } else if (ref == null) {
            jitter() to jitter()
        } else {
            (cx + jitter() * 3) to (cy + jitter() * 3)
        }
    }

    // ------------------------------------------------------------------ sizes and zoom levels

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** [morph] eased (smoothstep), so squares grow into tiles and shrink back without a jolt. */
    val morphE: Float get() = morph * morph * (3f - 2f * morph)

    private fun resize() {
        val t = morphE
        for (n in nodes.values) {
            when (n.kind) {
                // Every tile is a square, at every zoom level.
                Kind.Notebook -> { n.w = lerp(44f, NOTEBOOK_TILE, t); n.h = n.w }
                Kind.Loose, Kind.Page -> {
                    val tile = if (compact) COMPACT_PAGE_TILE else PAGE_TILE
                    val sq = if (n.kind == Kind.Loose) 18f else 24f
                    n.w = lerp(sq, tile, t); n.h = n.w
                }
                Kind.Ghost -> { n.w = lerp(16f, GHOST_TILE, t); n.h = n.w }
                Kind.EmptyGroup -> { n.w = lerp(60f, 220f, t); n.h = lerp(40f, 110f, t) }
            }
        }
    }

    private val tileOn get() = if (scene == null) 0.62f else 0.42f
    private val tileOff get() = if (scene == null) 0.55f else 0.36f
    private val dotsBelow get() = if (scene == null) 0.22f else 0.16f

    /** Discrete zoom levels with hysteresis, so small zoom changes never flicker between looks. */
    private fun updateLevel() {
        val k = cam.k
        val newLevel = when {
            level == 2 && k >= tileOff -> 2
            k >= tileOn -> 2
            k < dotsBelow -> 0
            else -> 1
        }
        if (newLevel != level) {
            val wasTiles = level == 2
            level = newLevel
            val target = if (level == 2) 1f else 0f
            if ((level == 2) != wasTiles) {
                morphTarget = target
                reheat(0.35f)
            }
        }
    }

    // ------------------------------------------------------------------ camera

    fun toWorld(sx: Float, sy: Float): Pair<Float, Float> = ((sx - cam.tx) / cam.k) to ((sy - cam.ty) / cam.k)
    fun toScreen(wx: Float, wy: Float): Pair<Float, Float> = (wx * cam.k + cam.tx) to (wy * cam.k + cam.ty)

    // Mouse-wheel zoom eases towards a target scale (as in the prototype) instead of jumping per notch.
    private var wheelK = 0f
    private var wheelFx = 0f
    private var wheelFy = 0f

    /** Wheel zoom about (fx, fy): notches add up, and the view glides to the result. */
    fun zoomAtSmooth(fx: Float, fy: Float, factor: Float) {
        camAnim = null
        val running = wheelK > 0f
        wheelK = ((if (running) wheelK else cam.k) * factor).coerceIn(MIN_K, MAX_K)
        wheelFx = fx
        wheelFy = fy
        if (!running) wake++
    }

    private fun stepWheel(dt: Float) {
        if (wheelK <= 0f) return
        val r = 1f - kotlin.math.exp(-dt * 16f)
        var nk = cam.k * (wheelK / cam.k).pow(r)
        if (abs(nk - wheelK) < wheelK * 0.002f) { nk = wheelK; wheelK = 0f }
        val f = nk / cam.k
        cam.tx = wheelFx - (wheelFx - cam.tx) * f
        cam.ty = wheelFy - (wheelFy - cam.ty) * f
        cam.k = nk
        cam.fitted = true
        updateLevel()
    }

    fun zoomAt(fx: Float, fy: Float, factor: Float) {
        camAnim = null
        wheelK = 0f
        val c = cam
        val nk = (c.k * factor).coerceIn(MIN_K, MAX_K)
        val f = nk / c.k
        c.tx = fx - (fx - c.tx) * f
        c.ty = fy - (fy - c.ty) * f
        c.k = nk
        c.fitted = true
        updateLevel()
        bump()
    }

    fun panBy(dx: Float, dy: Float) {
        camAnim = null
        wheelK = 0f
        cam.tx += dx
        cam.ty += dy
        cam.fitted = true
        bump()
    }

    fun setViewSize(w: Float, h: Float) {
        val first = viewW <= 1f
        viewW = w.coerceAtLeast(1f)
        viewH = h.coerceAtLeast(1f)
        if (first && nodes.isNotEmpty() && !cam.fitted) { prelayout(); fit(animate = false) }
        bump()
    }

    /** Fits all nodes (or the given box) into the view. */
    fun fit(animate: Boolean = true, box: FloatArray? = null) {
        val b = box ?: bounds() ?: return
        val pad = 60f
        val bw = (b[2] - b[0]).coerceAtLeast(1f)
        val bh = (b[3] - b[1]).coerceAtLeast(1f)
        var k = min((viewW - pad * 2) / bw, (viewH - pad * 2) / bh).coerceIn(MIN_K, 1.2f)
        // When fitting the library, prefer showing tiles if they fit at the tile zoom level.
        if (box == null && k > tileOn * 0.9f) k = max(k, tileOn)
        val to = Cam(viewW / 2 - (b[0] + b[2]) / 2 * k, viewH / 2 - (b[1] + b[3]) / 2 * k, k, true)
        if (animate) {
            camAnim = CamAnim(Cam(cam.tx, cam.ty, cam.k, true), to)
            wake++
        } else {
            cam.tx = to.tx; cam.ty = to.ty; cam.k = to.k; cam.fitted = true
            snapLevel()
        }
        bump()
    }

    /** Centres the view on a node and flashes it. */
    fun focus(key: String) {
        val n = nodes[key] ?: return
        val k = max(cam.k, tileOn + 0.05f)
        camAnim = CamAnim(Cam(cam.tx, cam.ty, cam.k, true), Cam(viewW / 2 - n.x * k, viewH / 2 - n.y * k, k, true))
        flashKey = key
        flashUntil = Platform.nowMillis() + 1600
        wake++
    }

    fun focusGroup(groupId: String) {
        val g = groups.firstOrNull { it.id == groupId }
        if (g != null) fit(box = floatArrayOf(g.l - 40f, g.t - 60f, g.r + 40f, g.b + 40f))
        else nodes["eg:$groupId"]?.let { focus(it.key) }
    }

    private fun snapLevel() {
        level = -1
        val k = cam.k
        level = when { k >= tileOn -> 2; k < dotsBelow -> 0; else -> 1 }
        morphTarget = if (level == 2) 1f else 0f
        morph = morphTarget
        resize()
    }

    fun bounds(): FloatArray? {
        if (nodes.isEmpty()) return null
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (n in nodes.values) {
            // fit on tile sizes so tiles have room after zooming in
            val hw = max(n.w, 110f) / 2; val hh = max(n.h, 70f) / 2
            l = min(l, n.x - hw); r = max(r, n.x + hw); t = min(t, n.y - hh); b = max(b, n.y + hh)
        }
        for (f in folders) { l = min(l, f.cx - f.r); r = max(r, f.cx + f.r); t = min(t, f.cy - f.r - 40f); b = max(b, f.cy + f.r) }
        return floatArrayOf(l, t, r, b)
    }

    // ------------------------------------------------------------------ frame loop

    fun reheat(a: Float = 0.6f) {
        alpha = max(alpha, a)
        settledSaved = false
        wake++
    }

    private fun bump() { tick++ }

    fun needsFrames(): Boolean =
        drift || alpha > 0.02f || morph != morphTarget || camAnim != null || wheelK > 0f || dragging != null || draggingGroup != null ||
            (flashKey != null && Platform.nowMillis() < flashUntil)

    /** One animation frame. Returns false when nothing is moving any more. */
    fun frame(nanos: Long): Boolean {
        val dt = if (lastFrame == 0L) 0.016f else ((nanos - lastFrame) / 1e9f).coerceIn(0f, 0.05f)
        lastFrame = nanos
        if (drift) driftClock += dt
        stepWheel(dt)
        if (morph != morphTarget) {
            val step = dt / 0.28f
            morph = if (morph < morphTarget) min(morphTarget, morph + step) else max(morphTarget, morph - step)
            resize()
        }
        camAnim?.let { a ->
            a.t = min(1f, a.t + dt / 0.35f)
            val e = 1f - (1f - a.t) * (1f - a.t) * (1f - a.t)
            cam.tx = lerp(a.from.tx, a.to.tx, e); cam.ty = lerp(a.from.ty, a.to.ty, e); cam.k = lerp(a.from.k, a.to.k, e)
            cam.fitted = true
            updateLevel()
            if (a.t >= 1f) camAnim = null
        }
        // The layout holds still while something is being dragged, so drop targets stay put.
        if (alpha > 0.02f && dragging == null && draggingGroup == null) {
            step()
            alpha *= 0.975f
        }
        shapes()
        if (flashKey != null && Platform.nowMillis() >= flashUntil) flashKey = null
        if (alpha <= 0.02f && !settledSaved && dragging == null && draggingGroup == null) {
            settledSaved = true
            saveNow()
        }
        bump()
        if (!needsFrames()) { lastFrame = 0L; return false }
        return true
    }

    // ------------------------------------------------------------------ simulation

    private fun step() {
        val list = nodes.values.toList()
        val lib = scene == null
        val a = alpha.coerceAtLeast(0.05f)

        // gravity towards the middle (weaker for clustered nodes, so clusters hold their place)
        for (n in list) {
            val g = if (n.cluster == null) 0.006f else 0.002f
            n.vx -= n.x * g * a; n.vy -= n.y * g * a
        }

        // cohesion: folder members (library) or group members (notebook view)
        val clusters = list.filter { it.cluster != null }.groupBy { it.cluster!! }
        for ((_, members) in clusters) {
            if (members.size < 2) continue
            val cx = members.map { it.x }.average().toFloat()
            val cy = members.map { it.y }.average().toFloat()
            for (m in members) { m.vx += (cx - m.x) * 0.045f * a; m.vy += (cy - m.y) * 0.045f * a }
        }

        // springs: page links (notebook view) and ghost tiles to their page
        val d = data
        if (d != null && !lib) {
            for (l in d.links) {
                val p = nodes["pg:${l.pageA}"] ?: continue
                val q = nodes["pg:${l.pageB}"] ?: continue
                spring(p, q, 300f, 0.02f * a)
            }
        }
        for (n in list) if (n.kind == Kind.Ghost) nodes[n.anchor ?: ""]?.let { spring(n, it, 200f, 0.08f * a) }

        // weak long-range repulsion keeps unrelated things apart
        forNearPairs(list, 800f) { p, q ->
            val dx = q.x - p.x; val dy = q.y - p.y
            val d2 = dx * dx + dy * dy + 100f
            if (d2 > 640000f) return@forNearPairs
            val f = 900f * a / d2
            p.vx -= dx * f; p.vy -= dy * f; q.vx += dx * f; q.vy += dy * f
        }

        // integrate
        for (n in list) {
            if (n.fixed) { n.vx = 0f; n.vy = 0f; continue }
            n.vx = (n.vx * 0.6f).coerceIn(-60f, 60f)
            n.vy = (n.vy * 0.6f).coerceIn(-60f, 60f)
            n.x += n.vx; n.y += n.vy
        }

        // collisions: boxes never overlap; extra gap between different folders or groups
        val reach = (list.maxOfOrNull { max(it.w, it.h) } ?: 0f) + 2 * 104f
        repeat(2) {
            forNearPairs(list, reach) { p, q ->
                var pad = if (lib) 34f else 26f
                if (p.cluster != q.cluster) pad += if (lib) 70f else 46f
                val dx = q.x - p.x; val dy = q.y - p.y
                val ox = (p.w + q.w) / 2 + pad - abs(dx)
                val oy = (p.h + q.h) / 2 + pad - abs(dy)
                if (ox <= 0f || oy <= 0f) return@forNearPairs
                val pw = if (p.fixed) 0f else if (q.fixed) 1f else 0.5f
                val qw = if (q.fixed) 0f else if (p.fixed) 1f else 0.5f
                if (ox < oy) {
                    val s = (if (dx >= 0f) 1f else -1f) * ox * 0.5f
                    p.x -= s * pw; q.x += s * qw
                } else {
                    val s = (if (dy >= 0f) 1f else -1f) * oy * 0.5f
                    p.y -= s * pw; q.y += s * qw
                }
            }
        }
    }

    /**
     * Calls [block] for every pair of nodes that may interact. Small maps check all pairs; large
     * ones (a notebook with hundreds of pages) use a grid of [cell]-sized squares and only compare
     * neighbouring squares, so each frame stays fast.
     */
    private fun forNearPairs(list: List<Node>, cell: Float, block: (Node, Node) -> Unit) {
        if (list.size <= 120) {
            for (i in list.indices) for (j in i + 1 until list.size) block(list[i], list[j])
            return
        }
        val c = cell.coerceAtLeast(50f)
        val gx = IntArray(list.size) { kotlin.math.floor(list[it].x / c).toInt() }
        val gy = IntArray(list.size) { kotlin.math.floor(list[it].y / c).toInt() }
        val grid = HashMap<Long, MutableList<Int>>()
        fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
        for (i in list.indices) grid.getOrPut(key(gx[i], gy[i])) { ArrayList(4) }.add(i)
        for (i in list.indices) {
            for (x in gx[i] - 1..gx[i] + 1) for (y in gy[i] - 1..gy[i] + 1) {
                val cellList = grid[key(x, y)] ?: continue
                for (j in cellList) if (j > i) block(list[i], list[j])
            }
        }
    }

    /** Runs the layout without drawing, so a first view opens already arranged. */
    private fun prelayout() {
        if (nodes.size > 1500) return
        alpha = 1f
        repeat(160) { step(); alpha *= 0.975f }
        shapes()
    }

    private fun spring(p: Node, q: Node, len: Float, k: Float) {
        val dx = q.x - p.x; val dy = q.y - p.y
        val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val f = (dist - len) / dist * k
        p.vx += dx * f; p.vy += dy * f; q.vx -= dx * f; q.vy -= dy * f
    }

    /** Folder circles (library) and group rectangles (notebook view), from their members. */
    private fun shapes() {
        val d = data ?: return
        val exclude = dragging?.key
        if (scene == null) {
            folders = nodes.values.filter { it.kind == Kind.Notebook && it.cluster != null && it.key != exclude }
                .groupBy { it.cluster!! }
                .mapNotNull { (fid, ms) ->
                    val f = d.folderById[fid] ?: return@mapNotNull null
                    val cx = ms.map { it.x }.average().toFloat()
                    val cy = ms.map { it.y }.average().toFloat()
                    val r = ms.maxOf { m -> sqrt((m.x - cx) * (m.x - cx) + (m.y - cy) * (m.y - cy)) + sqrt(m.w * m.w + m.h * m.h) / 2 } + 34f
                    FolderShape(fid, f.name, cx, cy, r)
                }
            groups = emptyList()
        } else {
            folders = emptyList()
            groups = nodes.values.filter { it.cluster != null && (it.kind == Kind.Page || it.kind == Kind.EmptyGroup) && it.key != exclude }
                .groupBy { it.cluster!! }
                .mapNotNull { (gid, ms) ->
                    val g = d.groupById[gid] ?: return@mapNotNull null
                    val pad = 22f
                    GroupShape(
                        gid, g.name, g.colour,
                        ms.minOf { it.x - it.w / 2 } - pad, ms.minOf { it.y - it.h / 2 } - pad,
                        ms.maxOf { it.x + it.w / 2 } + pad, ms.maxOf { it.y + it.h / 2 } + pad,
                        ms.count { it.kind == Kind.Page },
                    )
                }
        }
    }

    // ------------------------------------------------------------------ hit testing and dragging

    fun hitNode(wx: Float, wy: Float): Node? {
        val pad = 6f / cam.k
        return nodes.values.reversed().firstOrNull { it.kind != Kind.EmptyGroup && (ghostsOn || it.kind != Kind.Ghost) && it.contains(wx, wy, pad) }
    }

    /** A group's name label or border (to rename or drag the whole group). */
    fun hitGroupHandle(wx: Float, wy: Float): GroupShape? {
        val tol = 12f / cam.k
        return groups.firstOrNull { it.labelHit(wx, wy, 260f) || it.onBorder(wx, wy, tol) }
            ?: nodes.values.firstOrNull { it.kind == Kind.EmptyGroup && it.contains(wx, wy) }?.let { n -> groups.firstOrNull { it.id == n.ref } }
    }

    fun hitFolderLabel(wx: Float, wy: Float): FolderShape? =
        folders.firstOrNull { f -> abs(wx - f.cx) < 160f && wy < f.cy - f.r + 6f && wy > f.cy - f.r - 40f }

    fun startDrag(n: Node) {
        dragging = n
        n.fixed = true
        dropTarget = null
        dragScreenX = Float.MAX_VALUE
        shelfDrag = n.kind == Kind.Notebook && scene == null
        wake++
    }

    fun dragTo(n: Node, wx: Float, wy: Float) {
        n.x = wx; n.y = wy
        dropTarget = if (shelfDrag && dragScreenX < shelfZonePx) "shelf" else computeDropTarget(n)
        overShelf = dropTarget == "shelf"
        bump()
    }

    /** Applies the drop rules, then lets the layout settle. */
    fun endDrag(n: Node) {
        val target = dropTarget
        dragging = null
        dropTarget = null
        shelfDrag = false
        overShelf = false
        n.fixed = false
        when {
            target == null -> Unit
            n.kind == Kind.Notebook && target == "shelf" -> app.shelveNotebook(n.ref)
            // docking: notebook on notebook → share a folder; page on page → share a group
            n.kind == Kind.Notebook && target.startsWith("docknb:") -> {
                val other = nodes["nb:${target.removePrefix("docknb:")}"]
                if (other != null) {
                    if (other.cluster != null) app.setNotebookFolder(n.ref, other.cluster) else app.createFolderWith(listOf(other.ref, n.ref))
                }
            }
            n.kind == Kind.Page && target.startsWith("dockpg:") -> {
                val other = nodes["pg:${target.removePrefix("dockpg:")}"]
                val nb = scene
                if (other != null && nb != null) {
                    if (other.cluster != null) app.setPageGroup(n.ref, other.cluster) else app.createGroupWith(nb, listOf(other.ref, n.ref))
                }
            }
            n.kind == Kind.Notebook && target.startsWith("folder:") -> app.setNotebookFolder(n.ref, target.removePrefix("folder:"))
            n.kind == Kind.Notebook && target == "nofolder" -> app.setNotebookFolder(n.ref, null)
            n.kind == Kind.Loose && target.startsWith("nb:") -> app.movePageToNotebook(n.ref, target.removePrefix("nb:"))
            n.kind == Kind.Page && target.startsWith("group:") -> app.setPageGroup(n.ref, target.removePrefix("group:"))
            n.kind == Kind.Page && target == "nogroup" -> app.setPageGroup(n.ref, null)
        }
        reheat(0.5f)
    }

    private fun computeDropTarget(n: Node): String? {
        val cx = n.x; val cy = n.y
        return when (n.kind) {
            Kind.Notebook -> {
                nodes.values.firstOrNull { it !== n && it.kind == Kind.Notebook && it.contains(cx, cy, 8f / cam.k) }
                    ?.let { return "docknb:${it.ref}" }
                val inFolder = folders.firstOrNull { f -> (cx - f.cx) * (cx - f.cx) + (cy - f.cy) * (cy - f.cy) < f.r * f.r }
                when {
                    inFolder != null && inFolder.id != n.cluster -> "folder:${inFolder.id}"
                    inFolder == null && n.cluster != null -> "nofolder"
                    else -> null
                }
            }
            Kind.Loose -> nodes.values.firstOrNull { it.kind == Kind.Notebook && it.contains(cx, cy, 26f / cam.k) }?.let { "nb:${it.ref}" }
            Kind.Page -> {
                nodes.values.firstOrNull { it !== n && it.kind == Kind.Page && it.contains(cx, cy, 8f / cam.k) }
                    ?.let { return "dockpg:${it.ref}" }
                val g = groups.firstOrNull { it.inside(cx, cy) }
                when {
                    g != null && g.id != n.cluster -> "group:${g.id}"
                    g == null && n.cluster != null -> "nogroup"
                    else -> null
                }
            }
            else -> null
        }
    }

    fun startGroupDrag(groupId: String) {
        draggingGroup = groupId
        nodes.values.filter { it.cluster == groupId }.forEach { it.fixed = true }
        wake++
    }

    fun moveGroup(groupId: String, dx: Float, dy: Float) {
        nodes.values.filter { it.cluster == groupId }.forEach { it.x += dx; it.y += dy }
        bump()
    }

    fun endGroupDrag(groupId: String) {
        draggingGroup = null
        nodes.values.filter { it.cluster == groupId }.forEach { it.fixed = false }
        reheat(0.4f)
    }

    // ------------------------------------------------------------------ search

    /** Recomputes which nodes match the search; others are drawn faded. */
    fun updateSearch() {
        val d = data
        val q = query.trim().lowercase()
        if (d == null || q.isEmpty()) { matchKeys = null; matchGroups = emptySet(); bump(); return }
        val sc = searchScope
        fun pageMatch(p: PageEntity) = (sc == SearchScope.All || sc == SearchScope.Pages) &&
            (p.title.lowercase().contains(q) || (d.ids[p.id] ?: "").lowercase().contains(q) ||
                // Locked private pages show titles only, so only the title and ID are searched.
                (!app.isLocked(p) && (p.subheading.lowercase().contains(q) || p.tags.lowercase().contains(q) || app.inkTextOf(p).contains(q))))
        fun nbMatch(nb: NotebookEntity) = (sc == SearchScope.All || sc == SearchScope.Notebooks) &&
            (nb.name.lowercase().contains(q) || nb.code.lowercase().contains(q) || nb.subheading.lowercase().contains(q) || nb.description.lowercase().contains(q))
        val gm = if (sc == SearchScope.All || sc == SearchScope.Groups) d.groups.filter { it.name.lowercase().contains(q) }.map { it.id }.toSet() else emptySet()
        matchGroups = gm
        val keys = HashSet<String>()
        for (n in nodes.values) {
            val hit = when (n.kind) {
                Kind.Notebook -> d.nbById[n.ref]?.let { nb ->
                    nbMatch(nb) || d.pagesIn(nb.id).any { pageMatch(it) } || d.groups.any { it.notebookId == nb.id && it.id in gm }
                } ?: false
                Kind.Loose, Kind.Page, Kind.Ghost -> d.pageById[n.ref]?.let { p -> pageMatch(p) || (p.groupId != null && p.groupId in gm) } ?: false
                Kind.EmptyGroup -> n.ref in gm
            }
            if (hit) keys += n.key
        }
        matchKeys = keys
        bump()
    }

    fun isPrivate(p: PageEntity): Boolean = app.isPrivate(p)
    fun isLocked(p: PageEntity): Boolean = app.isLocked(p)
    val unlocked: Boolean get() = app.unlocked

    fun faded(n: Node): Boolean = matchKeys?.let { n.key !in it } ?: false
    fun groupMatched(id: String): Boolean = id in matchGroups
    val searching: Boolean get() = matchKeys != null

    // ------------------------------------------------------------------ persistence

    /** Writes positions of notebooks and pages (not ghosts or empty groups). */
    fun saveNow() {
        if (nodes.isEmpty()) return
        val nbs = HashMap<String, Pair<Float, Float>>()
        val pgs = HashMap<String, Pair<Float, Float>>()
        for (n in nodes.values) when (n.kind) {
            Kind.Notebook -> nbs[n.ref] = n.x to n.y
            Kind.Loose, Kind.Page -> pgs[n.ref] = n.x to n.y
            else -> Unit
        }
        app.saveMapPositions(nbs, pgs)
    }

    companion object {
        const val LIB = "__library__"
        /** Scene while a constellation switch is in progress: no real scene matches it. */
        const val SWITCHING = "__switching__"
        const val MIN_K = 0.06f
        const val MAX_K = 3f
    }
}
