package app.signotes.ui

import app.signotes.data.PageEntity
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import app.signotes.data.FolderEntity
import app.signotes.data.GroupEntity
import app.signotes.data.NOTEBOOK_COLOURS
import app.signotes.data.NotebookEntity
import app.signotes.map.MapData
import app.signotes.map.SearchScope
import app.signotes.model.LOOSE_CODE
import app.signotes.model.dotDate
import app.signotes.state.AppState
import app.signotes.state.AppGraph
import app.signotes.state.ExportTarget

/** Map view: toolbar, then the map canvas (or the tree), with search, menus and dialogs. */
@Composable
fun MapScreen(state: AppState, data: LibraryData, md: MapData) {
    val map = state.map
    val prefs = state.prefs
    val scene = prefs.openNotebookId?.takeIf { md.nbById.containsKey(it) }
    val sceneNb = scene?.let { md.nbById[it] }

    var menu by remember { mutableStateOf<Pair<MapTarget, Offset>?>(null) }
    var editNb by remember { mutableStateOf<NotebookEntity?>(null) }
    var creatingNb by remember { mutableStateOf(false) }
    var groupDlg by remember { mutableStateOf<GroupEntity?>(null) }
    var creatingGroup by remember { mutableStateOf(false) }
    var folderDlg by remember { mutableStateOf<FolderEntity?>(null) }
    var movePage by remember { mutableStateOf<String?>(null) }
    var deletePage by remember { mutableStateOf<String?>(null) }
    // Move to constellation: (notebook id, loose page id), one of them set.
    var moveOut by remember { mutableStateOf<Pair<String?, String?>?>(null) }
    // Declutter: the empty untitled pages found, and whether it looked inside every notebook.
    var clutter by remember { mutableStateOf<Pair<List<PageEntity>, Boolean>?>(null) }
    val clutterScope = rememberCoroutineScope()
    fun findClutter(all: Boolean) { clutterScope.launch { clutter = state.clutter(all, scene) to all } }
    LaunchedEffect(scene) { map.linkFrom = null }

    LaunchedEffect(map.query, map.searchScope) { map.updateSearch() }

    // Notebook badge: folded by default for each notebook; entering from a tile morphs the tile into it.
    var badgeOpen by remember(scene) { mutableStateOf(false) }
    var badgeRect by remember(scene) { mutableStateOf<Rect?>(null) }
    val morphFrom = state.nbMorph?.takeIf { it.first == scene }?.second
    val morphP = remember { Animatable(1f) }
    var morphStarted by remember(scene) { mutableStateOf(false) }
    LaunchedEffect(scene) { if (state.nbMorph != null && state.nbMorph?.first != scene) state.nbMorph = null }
    LaunchedEffect(morphFrom, badgeRect != null) {
        if (morphFrom == null || badgeRect == null) return@LaunchedEffect
        morphP.snapTo(0f)
        morphStarted = true
        morphP.animateTo(1f, tween(480, easing = FastOutSlowInEasing))
        morphStarted = false
        state.nbMorph = null
    }

    // Shelf: where the content area and the map sit on screen, and a book being dragged off the shelf.
    val density = LocalDensity.current
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var mapOrigin by remember { mutableStateOf(Offset.Zero) }
    var shelfDrag by remember { mutableStateOf<Pair<String, Offset>?>(null) }
    val shelfCount = data.notebooks.count { it.shelved }
    val compact = LocalCompact.current
    // Where a dragged notebook counts as "on the shelf": the pane beside the map (x < 0), the pane
    // over the map (phone), or the strip shown while the pane is closed.
    val shelfOverPx = if (prefs.shelfOpen && compact) with(density) { SHELF_WIDTH.toPx() } else 0f
    SideEffect { map.shelfZonePx = if (prefs.shelfOpen) shelfOverPx else with(density) { 96.dp.toPx() } }

    fun dropFromShelf(id: String, root: Offset) {
        val local = root - mapOrigin
        if (local.x <= shelfOverPx) return
        if (!prefs.mapTree && scene == null) {
            val (wx, wy) = map.toWorld(local.x, local.y)
            state.unshelveNotebook(id, wx, wy)
        } else state.unshelveNotebook(id)
    }

    // After docking creates a folder or group, open its rename dialog as soon as it appears.
    LaunchedEffect(state.renameRequest, md) {
        val r = state.renameRequest ?: return@LaunchedEffect
        val id = r.substringAfter(':')
        when {
            r.startsWith("folder:") -> md.folderById[id]?.let { folderDlg = it; state.renameRequest = null }
            r.startsWith("group:") -> md.groupById[id]?.let { groupDlg = it; state.renameRequest = null }
        }
    }

    val actions = MapActions(
        openPage = { state.openPage(it) },
        enterNotebook = { state.enterNotebook(it) },
        menu = { t, p -> menu = t to p },
        renameGroup = { id -> groupDlg = md.groupById[id] },
        renameFolder = { id -> folderDlg = md.folderById[id] },
        link = { a, b -> state.linkPages(a, b); if (!prefs.showLinks) state.updatePrefs { it.copy(showLinks = true) } },
    )

    Column(Modifier.fillMaxSize().background(Sg.bg)) {
        TopBar(state, data.pageById)
        ConstellationBar(state)

        // ---- toolbar (phone: buttons row, then search row) ----
        val searchRow: @Composable RowScope.() -> Unit = {
            Field(map.query, { map.query = it.take(60) }, if (compact) Modifier.weight(1f) else Modifier.width(200.dp), placeholder = "Search", size = 13.sp)
            Row {
                SearchScope.entries.forEach { sc ->
                    SqButton(if (compact) sc.label.take(5) else sc.label, { map.searchScope = sc }, selected = map.searchScope == sc, minHeight = if (compact) 34.dp else 38.dp, size = if (compact) 10.sp else 11.sp)
                }
            }
        }
        Column(Modifier.fillMaxWidth().bottomRule(Sg.soft, 1.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = if (compact) 8.dp else 12.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SqButton(if (shelfCount > 0) "Shelf ($shelfCount)" else "Shelf", { state.updatePrefs { it.copy(shelfOpen = !it.shelfOpen) } }, selected = prefs.shelfOpen, minHeight = 38.dp, size = 12.sp)
                if (scene != null) SqButton("← Library", { state.enterNotebook(null) }, minHeight = 38.dp)
                SqButton("+ New page", { state.newPage(scene) }, accent = true, minHeight = 38.dp)
                if (scene == null) SqButton("+ New notebook", { creatingNb = true }, minHeight = 38.dp)
                else SqButton("+ New group", { creatingGroup = true }, minHeight = 38.dp)
                Row {
                    SqButton("Map", { state.updatePrefs { it.copy(mapTree = false) } }, selected = !prefs.mapTree, minHeight = 38.dp, size = 12.sp)
                    SqButton("Tree", { state.updatePrefs { it.copy(mapTree = true) } }, selected = prefs.mapTree, minHeight = 38.dp, size = 12.sp)
                }
                SqButton("Export", { state.exportRequest = scene?.let { ExportTarget.Notebook(it) } ?: ExportTarget.All }, minHeight = 38.dp, size = 12.sp)
                SqButton("Compact pages", { state.updatePrefs { it.copy(compactPages = !it.compactPages) } }, selected = prefs.compactPages, minHeight = 38.dp, size = 12.sp)
                if (!prefs.mapTree) {
                    SqButton("Links", { state.updatePrefs { it.copy(showLinks = !it.showLinks) } }, selected = prefs.showLinks, minHeight = 38.dp, size = 12.sp)
                    SqButton("Fit", { map.fit() }, minHeight = 38.dp, size = 12.sp)
                }
                // Declutter: empty untitled pages on this map; long-press for every notebook too.
                SqButton("Declutter", { findClutter(false) }, minHeight = 38.dp, size = 12.sp, onLongClick = { findClutter(true) })
            }
            if (!compact) searchRow()
        }
        if (compact) Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) { searchRow() }
        }

        // ---- content: shelf pane (optional) + map or tree ----
        Box(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned { rootOrigin = it.positionInRoot() }) {
        Row(Modifier.fillMaxSize()) {
        if (prefs.shelfOpen && !compact) {
            ShelfPane(
                state, data, dropping = map.overShelf,
                onDrag = { id, p -> shelfDrag = id?.let { it to p } },
                onDrop = { id, p -> dropFromShelf(id, p) },
                onClose = { state.updatePrefs { it.copy(shelfOpen = false) } },
            )
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().onGloballyPositioned { mapOrigin = it.positionInRoot() }) {
            // Phone: the shelf opens over the map instead of beside it.
            if (prefs.shelfOpen && compact) {
                Box(Modifier.zIndex(3f).align(Alignment.CenterStart)) {
                    ShelfPane(
                        state, data, dropping = map.overShelf,
                        onDrag = { id, p -> shelfDrag = id?.let { it to p } },
                        onDrop = { id, p -> dropFromShelf(id, p) },
                        onClose = { state.updatePrefs { it.copy(shelfOpen = false) } },
                    )
                }
            }
            // With the shelf closed, dragging a notebook shows a drop strip at the left edge.
            if (!prefs.shelfOpen && map.shelfDrag && !prefs.mapTree) {
                Box(
                    Modifier.zIndex(2f).align(Alignment.CenterStart).fillMaxHeight().width(96.dp)
                        .background(if (map.overShelf) Sg.acc.copy(alpha = 0.25f) else Sg.bg.copy(alpha = 0.9f))
                        .border(if (map.overShelf) 3.dp else 1.5.dp, if (map.overShelf) Sg.acc else Sg.ink),
                    contentAlignment = Alignment.Center,
                ) { Txt("Shelf", weight = FontWeight.Bold, color = if (map.overShelf) Sg.acc else Sg.ink) }
            }
            if (prefs.mapTree) {
                TreeView(state, md, onShowOnMap = { nbId -> state.updatePrefs { it.copy(mapTree = false, openNotebookId = nbId) } })
            } else {
                MapView(map, md, scene, prefs.compactPages, prefs.showLinks, actions, Modifier.fillMaxSize().background(Sg.canvas).dots(), drift = prefs.mapDrift)
                if (sceneNb != null) {
                    NotebookBadge(
                        sceneNb, md, badgeOpen,
                        Modifier.align(Alignment.BottomStart).padding(14.dp)
                            .graphicsLayer { alpha = if (morphFrom == null) 1f else if (!morphStarted) 0f else ((morphP.value - 0.7f) / 0.3f).coerceIn(0f, 1f) }
                            .onGloballyPositioned { c -> val o = c.positionInRoot(); badgeRect = Rect(o, Size(c.size.width.toFloat(), c.size.height.toFloat())) },
                        onToggle = { badgeOpen = !badgeOpen },
                        onEdit = { editNb = sceneNb },
                        onExport = { state.exportRequest = ExportTarget.Notebook(sceneNb.id) },
                    )
                    val br = badgeRect
                    if (morphFrom != null && morphStarted && br != null) BadgeMorph(morphFrom, br, mapOrigin, morphP.value, sceneNb.code)
                }
                // "Link to…": pick the other page.
                map.linkFrom?.let { from ->
                    Row(
                        Modifier.align(Alignment.TopCenter).padding(10.dp).hardShadow(3.dp).background(Sg.bg).border(Sg.border, Sg.acc).padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Txt("Tap a page to link it to “${md.pageById[from]?.title?.ifBlank { "Untitled" } ?: "this page"}”", size = 12.sp, weight = FontWeight.Bold)
                        SqButton("Cancel", { map.linkFrom = null; map.tick++ }, minHeight = 34.dp, size = 12.sp)
                    }
                }
                if (!compact) Txt(
                    "Tap or double-click to open · drag to move · drag from a page's edge to link · long-press or right-click for more · pinch or scroll to zoom",
                    Modifier.align(Alignment.BottomEnd).padding(14.dp).background(Sg.bg).padding(horizontal = 6.dp, vertical = 2.dp),
                    size = 11.sp, color = Sg.mute,
                )
                if (md.notebooks.isEmpty() && md.pages.isEmpty()) {
                    Txt("Nothing here yet. Make a notebook, or start a loose page.", Modifier.align(Alignment.Center).background(Sg.bg).padding(12.dp), color = Sg.mute)
                }
            }
            if (map.query.isNotBlank()) {
                SearchResults(state, md, Modifier.align(Alignment.TopEnd).padding(10.dp)) { map.query = "" }
            }
            menu?.let { (target, pos) ->
                NodeMenu(
                    target, pos, md, scene,
                    onDismiss = { menu = null },
                    onOpenPage = { state.openPage(it) },
                    onEnterNotebook = { state.enterNotebook(it) },
                    onEditNotebook = { editNb = md.nbById[it] },
                    onNewPageIn = { state.newPage(it) },
                    onMovePage = { movePage = it },
                    onDeletePage = { deletePage = it },
                    onLinkFrom = { map.linkFrom = it; map.tick++ },
                    onMoveOut = { nb, pg -> moveOut = nb to pg },
                    onUngroup = { state.setPageGroup(it, null) },
                    onRenameGroup = { groupDlg = md.groupById[it] },
                    onDeleteGroup = { state.deleteGroup(it) },
                    onRenameFolder = { folderDlg = md.folderById[it] },
                    onDeleteFolder = { state.deleteFolder(it) },
                    onNewNotebookAt = { wx, wy -> map.spawnNextAt(wx, wy, notebook = true); creatingNb = true },
                    onNewPageAt = { wx, wy -> map.spawnNextAt(wx, wy, notebook = false); state.newPage(scene) },
                    onNewGroup = { creatingGroup = true },
                )
            }
        }
        }
        // the book being dragged off the shelf follows the pointer
        shelfDrag?.let { (id, p) ->
            data.notebook(id)?.let { nb ->
                val local = p - rootOrigin
                BookGhost(nb, Modifier.zIndex(5f).offset { IntOffset(local.x.roundToInt() - 40, local.y.roundToInt() - 24) })
            }
        }
        }
    }

    // ---- dialogs ----
    if (creatingNb || editNb != null) {
        val ex = editNb
        NotebookDialog(
            existing = ex,
            notebooks = md.notebooks,
            folders = md.folders,
            onSave = { name, code, sub, desc, colour, folderId, newFolder, priv ->
                state.saveNotebook(ex, name, code, sub, desc, colour, folderId, newFolder, priv)
            },
            onDelete = { state.deleteNotebook(it); if (scene == it.id) state.enterNotebook(null) },
            onDismiss = { creatingNb = false; editNb = null },
        )
    }
    if ((creatingGroup && scene != null) || groupDlg != null) {
        GroupDialog(
            existing = groupDlg,
            onSave = { name, colour ->
                val g = groupDlg
                if (g == null) state.createGroup(scene!!, name, colour) else state.updateGroup(g.id, name, colour)
            },
            onDelete = { state.deleteGroup(it) },
            onDismiss = { creatingGroup = false; groupDlg = null },
        )
    }
    folderDlg?.let { f ->
        FolderDialog(f, onRename = { state.renameFolder(f.id, it) }, onDelete = { state.deleteFolder(f.id) }, onDismiss = { folderDlg = null })
    }
    moveOut?.let { (nbId, pgId) ->
        val what = nbId?.let { id -> md.nbById[id]?.let { "${it.code} · ${it.name}" } } ?: pgId?.let { id -> "“${md.pageById[id]?.title?.ifBlank { "Untitled" } ?: "page"}”" } ?: ""
        MoveToConstellationDialog(state, what, { t -> state.moveToConstellation(t.id, notebookId = nbId, pageId = pgId) }, { moveOut = null })
    }
    clutter?.let { (found, all) ->
        val where = if (all) "in this constellation, inside notebooks too" else scene?.let { md.nbById[it]?.let { nb -> "in ${nb.code} · ${nb.name}" } } ?: "among the loose pages"
        if (found.isEmpty()) {
            SgDialog("Declutter", { clutter = null }, width = 420.dp) {
                Txt("No empty untitled pages $where.", size = 13.sp)
                if (!all) Txt("Long-press Declutter to look inside every notebook.", size = 12.sp, color = Sg.mute)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SqButton("Done", { clutter = null }, selected = true) }
            }
        } else ConfirmDialog(
            "Delete ${found.size} empty page${if (found.size == 1) "" else "s"}?",
            "Untitled pages with nothing on them $where. Pages with a title, ink, text, images or links stay.",
            "Delete ${found.size}",
            { state.declutter(found); clutter = null },
            { clutter = null },
        )
    }
    deletePage?.let { pid ->
        val p = md.pageById[pid]
        if (p != null) ConfirmDialog(
            "Delete “${p.title.ifBlank { "Untitled" }}”?",
            "${md.ids[pid] ?: "This page"} is deleted, with its ink, images and links.",
            "Delete",
            { state.deletePage(p); deletePage = null },
            { deletePage = null },
        )
    }
    movePage?.let { pid ->
        val p = md.pageById[pid]
        if (p != null) {
            SgDialog("Move page", { movePage = null }, width = 420.dp) {
                Txt("“${p.title.ifBlank { "Untitled" }}” moves to the notebook you pick. Its ID changes to that notebook's code.", size = 13.sp, color = Sg.mute)
                NotebookPicker(p.notebookId, md.notebooks, { id -> state.movePageToNotebook(pid, id); movePage = null })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SqButton("Cancel", { movePage = null }) }
            }
        }
    }
}

/**
 * The open notebook's badge, bottom left. Collapsed: code box, name, date and colour. Click it to
 * expand into a tile with page and group counts, subheading, description and links (click again to fold).
 */
@Composable
private fun NotebookBadge(
    nb: NotebookEntity, md: MapData, expanded: Boolean, modifier: Modifier,
    onToggle: () -> Unit, onEdit: () -> Unit, onExport: () -> Unit,
) {
    val pages = md.pagesIn(nb.id)
    val groups = md.groups.count { it.notebookId == nb.id }
    val last = pages.maxOfOrNull { it.updatedAt } ?: nb.updatedAt
    val compact = LocalCompact.current
    Row(
        modifier
            .widthIn(max = if (compact) 340.dp else 460.dp)
            .background(Sg.notebookTile)
            .border(3.dp, Sg.ink)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onToggle)
            .animateContentSize(tween(260, easing = FastOutSlowInEasing))
            .padding(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(if (expanded) 72.dp else 52.dp).border(1.5.dp, Sg.notebookInk), contentAlignment = Alignment.Center) {
            Txt(nb.code, size = if (expanded) 28.sp else 20.sp, weight = FontWeight.Bold, color = Sg.notebookInk, maxLines = 1)
        }
        Column(Modifier.padding(start = 12.dp, end = 4.dp).weight(1f, fill = false)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt(nb.name, Modifier.weight(1f, fill = false), size = if (expanded) 22.sp else 17.sp, weight = FontWeight.Bold, color = Sg.notebookInk, maxLines = if (expanded) 2 else 1)
                Txt(dotDate(last), size = if (expanded) 15.sp else 13.sp, color = Sg.notebookMute, maxLines = 1)
                Box(Modifier.size(14.dp).background(parseHex(nb.colour) ?: Sg.mute).border(1.dp, Sg.notebookInk))
            }
            if (!expanded) {
                val line = nb.subheading.ifBlank { "${pages.size} page${if (pages.size == 1) "" else "s"}" }
                Txt(line, size = 12.sp, color = Sg.notebookMute, maxLines = 1)
            } else {
                Txt(
                    "${pages.size.toString().padStart(2, '0')} page${if (pages.size == 1) "" else "s"} · $groups group${if (groups == 1) "" else "s"}" +
                        (if (nb.isPrivate) " · private" else ""),
                    size = 12.sp, color = Sg.notebookMute,
                )
                if (nb.subheading.isNotBlank()) Txt(nb.subheading, Modifier.padding(top = 4.dp), size = 14.sp, weight = FontWeight.Medium, color = Sg.notebookInk)
                if (nb.description.isNotBlank()) Txt(nb.description, Modifier.padding(top = 2.dp), size = 13.sp, color = Sg.notebookDesc, maxLines = 6)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    LinkText("Edit notebook", onEdit)
                    LinkText("Export notebook", onExport)
                }
            }
        }
    }
}

/** A context-menu row: soft grey under the mouse, as in the prototype; delete rows in the accent on hover. */
@Composable
internal fun MenuRow(label: String, danger: Boolean = false, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Txt(
        label,
        Modifier.fillMaxWidth()
            .background(if (hovered) (if (danger) Sg.acc else Sg.soft) else Sg.bg)
            .hoverable(src)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        maxLines = 1,
    )
}

@Composable
private fun LinkText(label: String, onClick: () -> Unit) {
    BasicText(
        label,
        Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick).padding(vertical = 4.dp),
        style = TextStyle(fontFamily = LocalFont.current, fontSize = 13.sp, color = Sg.notebookInk, textDecoration = TextDecoration.Underline),
    )
}

/**
 * Entering a notebook from the map: a black notebook tile grows/shrinks from where the notebook tile was to
 * where the badge sits, then hands over to the badge. [from] and [to] are root pixels; [origin] is
 * the map box's root position.
 */
@Composable
private fun BadgeMorph(from: Rect, to: Rect, origin: Offset, p: Float, code: String) {
    val density = LocalDensity.current
    fun lerp(a: Float, b: Float) = a + (b - a) * p
    val l = lerp(from.left, to.left) - origin.x
    val t = lerp(from.top, to.top) - origin.y
    val w = lerp(from.width, to.width)
    val h = lerp(from.height, to.height)
    val alpha = if (p < 0.82f) 1f else ((1f - p) / 0.18f).coerceIn(0f, 1f)
    with(density) {
        Box(
            Modifier.zIndex(4f)
                .offset { IntOffset(l.roundToInt(), t.roundToInt()) }
                .size(w.toDp(), h.toDp())
                .graphicsLayer { this.alpha = alpha }
                .background(Sg.notebookTile)
                .border(3.dp, Sg.ink)
                .padding(10.dp),
        ) {
            Box(Modifier.size(52.dp).border(1.5.dp, Sg.notebookInk), contentAlignment = Alignment.Center) {
                Txt(code, size = 20.sp, weight = FontWeight.Bold, color = Sg.notebookInk, maxLines = 1)
            }
        }
    }
}

@Composable
private fun NodeMenu(
    target: MapTarget, pos: Offset, md: MapData, scene: String?,
    onDismiss: () -> Unit,
    onOpenPage: (String) -> Unit,
    onEnterNotebook: (String) -> Unit,
    onEditNotebook: (String) -> Unit,
    onNewPageIn: (String) -> Unit,
    onMovePage: (String) -> Unit,
    onDeletePage: (String) -> Unit,
    onLinkFrom: (String) -> Unit,
    onMoveOut: (notebookId: String?, pageId: String?) -> Unit,
    onUngroup: (String) -> Unit,
    onRenameGroup: (String) -> Unit,
    onDeleteGroup: (String) -> Unit,
    onRenameFolder: (String) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onNewNotebookAt: (Float, Float) -> Unit = { _, _ -> },
    onNewPageAt: (Float, Float) -> Unit = { _, _ -> },
    onNewGroup: () -> Unit = {},
) {
    val items = ArrayList<Pair<String, () -> Unit>>()
    val title: String
    when (target) {
        is MapTarget.Notebook -> {
            val nb = md.nbById[target.id]
            title = nb?.let { "${it.code} · ${it.name}" } ?: "Notebook"
            items += "Open notebook" to { onEnterNotebook(target.id) }
            items += "Edit notebook" to { onEditNotebook(target.id) }
            items += "New page here" to { onNewPageIn(target.id) }
            items += "Export notebook…" to { AppGraph.state.exportRequest = ExportTarget.Notebook(target.id) }
            items += "Move to shelf" to { AppGraph.state.shelveNotebook(target.id) }
            items += "Move to constellation…" to { onMoveOut(target.id, null) }
            val st = AppGraph.state
            if (nb != null && (nb.isPrivate || md.pageById.values.any { it.notebookId == nb.id && it.isPrivate })) {
                items += "Clear private settings inside…" to { st.clearPrivateRequest = st.activeId to nb.id }
            }
        }
        is MapTarget.Page -> if (md.pageById[target.id] == null && md.foreign.containsKey(target.id)) {
            // A ghost tile into another constellation: it can only be opened from here.
            val f = md.foreign.getValue(target.id)
            title = if (f.locked) f.label else "${f.label}  ${f.title.ifBlank { "Untitled" }}"
            items += "Open page (loads ${f.code})" to { onOpenPage(target.id) }
        } else {
            val p = md.pageById[target.id]
            title = p?.let { "${md.ids[it.id] ?: ""}  ${it.title.ifBlank { "Untitled" }}" } ?: "Page"
            items += "Open page" to { onOpenPage(target.id) }
            items += "Link to…" to { onLinkFrom(target.id) }
            items += "Move to notebook…" to { onMovePage(target.id) }
            // Pages in a notebook move with their notebook; a loose page can move on its own.
            if (p != null && p.notebookId == null) items += "Move to constellation…" to { onMoveOut(null, target.id) }
            items += "Export page…" to { AppGraph.state.exportRequest = ExportTarget.Page(target.id) }
            if (p != null && p.groupId != null && p.notebookId == scene) items += "Remove from group" to { onUngroup(target.id) }
            items += "Delete page…" to { onDeletePage(target.id) }
        }
        is MapTarget.Group -> {
            title = md.groupById[target.id]?.name ?: "Group"
            items += "Rename group" to { onRenameGroup(target.id) }
            items += "Delete group (keeps its pages)" to { onDeleteGroup(target.id) }
        }
        is MapTarget.Folder -> {
            title = md.folderById[target.id]?.name ?: "Folder"
            items += "Rename folder" to { onRenameFolder(target.id) }
            items += "Delete folder (keeps its notebooks)" to { onDeleteFolder(target.id) }
        }
        is MapTarget.Empty -> {
            if (scene == null) {
                title = "Map"
                items += "New notebook here…" to { onNewNotebookAt(target.wx, target.wy) }
                items += "New loose page here" to { onNewPageAt(target.wx, target.wy) }
            } else {
                title = md.nbById[scene]?.let { "${it.code} · ${it.name}" } ?: "Notebook"
                items += "New page here" to { onNewPageAt(target.wx, target.wy) }
                items += "New group…" to onNewGroup
            }
        }
    }
    Popup(offset = IntOffset(pos.x.toInt() + 8, pos.y.toInt() + 8), onDismissRequest = onDismiss) {
        app.signotes.platform.PenBlock()
        Column(Modifier.widthIn(min = 220.dp, max = 300.dp).hardShadow(5.dp).background(Sg.bg).border(Sg.border, Sg.ink)) {
            Txt(title, Modifier.fillMaxWidth().bottomRule(Sg.soft, 1.dp).padding(horizontal = 12.dp, vertical = 8.dp), size = 12.sp, color = Sg.mute, maxLines = 1)
            items.forEach { (label, act) -> MenuRow(label, danger = label.startsWith("Delete")) { onDismiss(); act() } }
        }
    }
}

@Composable
private fun SearchResults(state: AppState, md: MapData, modifier: Modifier, onDone: () -> Unit) {
    val map = state.map
    val q = map.query.trim().lowercase()
    val sc = map.searchScope
    val nbs = if (sc == SearchScope.All || sc == SearchScope.Notebooks) md.notebooks.filter {
        it.name.lowercase().contains(q) || it.code.lowercase().contains(q) || it.subheading.lowercase().contains(q) || it.description.lowercase().contains(q)
    } else emptyList()
    val grs = if (sc == SearchScope.All || sc == SearchScope.Groups) md.groups.filter { it.name.lowercase().contains(q) } else emptyList()
    // Shelved notebooks aren't on the map, but can still be found (and brought back).
    // The shelf toggle chooses: notebook names only, or everything in them (details, pages, handwriting).
    val shelfAll = state.prefs.shelfSearchAll
    val shelvedNbs = state.notebooks.value.filter { it.shelved }
    val shelvedIds = shelvedNbs.map { it.id }.toSet()
    val shelvedHits = if (sc == SearchScope.All || sc == SearchScope.Notebooks) shelvedNbs.filter {
        it.name.lowercase().contains(q) || it.code.lowercase().contains(q) ||
            (shelfAll && (it.subheading.lowercase().contains(q) || it.description.lowercase().contains(q)))
    } else emptyList()
    val shelvedPages = if (shelfAll && (sc == SearchScope.All || sc == SearchScope.Pages)) state.pages.value.filter {
        it.notebookId in shelvedIds && (
            it.title.lowercase().contains(q) || (md.ids[it.id] ?: "").lowercase().contains(q) ||
                (!state.isLocked(it) && (it.subheading.lowercase().contains(q) || it.tags.lowercase().contains(q) || state.inkTextOf(it).contains(q)))
            )
    } else emptyList()
    val pgs = if (sc == SearchScope.All || sc == SearchScope.Pages) md.pages.filter {
        it.title.lowercase().contains(q) || (md.ids[it.id] ?: "").lowercase().contains(q) ||
            (!state.isLocked(it) && (it.subheading.lowercase().contains(q) || it.tags.lowercase().contains(q) || state.inkTextOf(it).contains(q)))
    } else emptyList()

    fun showOnMap() = state.updatePrefs { it.copy(mapTree = false) }

    Column(
        modifier.widthIn(max = 340.dp).fillMaxWidth().heightIn(max = 460.dp).hardShadow(5.dp).background(Sg.bg).border(Sg.border, Sg.ink).verticalScroll(rememberScrollState()),
    ) {
        val total = nbs.size + grs.size + pgs.size + shelvedHits.size + shelvedPages.size
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(if (total == 0) "No matches" else "$total match${if (total == 1) "" else "es"}", Modifier.weight(1f), size = 12.sp, color = Sg.mute)
            if (shelvedNbs.isNotEmpty()) {
                Txt("Shelf", Modifier.padding(end = 6.dp), size = 11.sp, color = Sg.mute)
                SqButton("Names", { state.updatePrefs { it.copy(shelfSearchAll = false) } }, selected = !shelfAll, minHeight = 28.dp, size = 10.sp)
                SqButton("All", { state.updatePrefs { it.copy(shelfSearchAll = true) } }, selected = shelfAll, minHeight = 28.dp, size = 10.sp)
            }
        }
        nbs.take(20).forEach { nb ->
            ResultRow(nb.code, nb.name, "Notebook", parseHex(nb.colour)) {
                showOnMap()
                map.pendingFocus = "nb:${nb.id}"
                if (state.prefs.openNotebookId != null) state.enterNotebook(null) else { map.pendingFocus = null; map.focus("nb:${nb.id}") }
            }
        }
        shelvedHits.take(10).forEach { nb ->
            ResultRow(nb.code, nb.name, "On the shelf · tap to bring back", parseHex(nb.colour)) {
                showOnMap()
                state.enterNotebook(nb.id)
                onDone()
            }
        }
        shelvedPages.sortedByDescending { it.updatedAt }.take(20).forEach { p ->
            val nb = shelvedNbs.firstOrNull { it.id == p.notebookId }
            val ink = state.inkTextOf(p)
            val at = if (p.title.lowercase().contains(q)) -1 else ink.indexOf(q)
            val sub = if (at >= 0) "On the shelf · …" + ink.substring(maxOf(0, at - 12), minOf(ink.length, at + q.length + 18)).replace('\n', ' ') + "…"
            else "On the shelf · ${md.ids[p.id] ?: ""}"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ResultRow(nb?.code ?: "", p.title.ifBlank { "Untitled" }, sub, parseHex(nb?.colour ?: "#0A0A0A")) { state.openPage(p.id); onDone() }
                }
                SqButton("Open", { state.openPage(p.id); onDone() }, Modifier.padding(end = 8.dp), minHeight = 32.dp, size = 11.sp)
            }
        }
        grs.take(20).forEach { g ->
            val nb = md.nbById[g.notebookId ?: ""]
            ResultRow("▢", g.name, "Group in ${nb?.name ?: "?"}", parseHex(g.colour)) {
                showOnMap()
                if (nb != null) {
                    if (state.prefs.openNotebookId == nb.id) map.focusGroup(g.id) else { map.pendingGroup = g.id; state.enterNotebook(nb.id) }
                }
            }
        }
        pgs.take(40).forEach { p ->
            val nb = md.nbById[p.notebookId ?: ""]
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                                        // When only the handwriting matched, show where.
                    val ink = state.inkTextOf(p)
                    val at = if (p.title.lowercase().contains(q)) -1 else ink.indexOf(q)
                    val sub = if (at >= 0) "Handwriting: …" + ink.substring(maxOf(0, at - 16), minOf(ink.length, at + q.length + 24)).replace('\n', ' ') + "…"
                    else "${md.ids[p.id] ?: ""} · ${dotDate(p.pageDate)}"
                    ResultRow(md.ids[p.id]?.substringBefore('-') ?: LOOSE_CODE, p.title.ifBlank { "Untitled" }, sub, parseHex(nb?.colour ?: "#0A0A0A")) {
                        showOnMap()
                        val key = if (nb != null) "pg:${p.id}" else "lp:${p.id}"
                        val targetScene = nb?.id
                        if (state.prefs.openNotebookId == targetScene || (targetScene == null && state.prefs.openNotebookId == null)) map.focus(key)
                        else { map.pendingFocus = key; state.enterNotebook(targetScene) }
                    }
                }
                SqButton("Open", { state.openPage(p.id); onDone() }, Modifier.padding(end = 8.dp), minHeight = 32.dp, size = 11.sp)
            }
        }
    }
}

@Composable
private fun ResultRow(code: String, title: String, sub: String, colour: androidx.compose.ui.graphics.Color?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(colour ?: Sg.mute).border(1.dp, Sg.ink))
        Txt(code, Modifier.padding(start = 8.dp).width(28.dp), size = 12.sp, weight = FontWeight.Bold, maxLines = 1)
        Column(Modifier.padding(start = 6.dp)) {
            Txt(title, weight = FontWeight.Medium, maxLines = 1, size = 13.sp)
            Txt(sub, size = 11.sp, color = Sg.mute, maxLines = 1)
        }
    }
}

@Composable
fun GroupDialog(existing: GroupEntity?, onSave: (String, String) -> Unit, onDelete: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var colour by remember { mutableStateOf(existing?.colour ?: NOTEBOOK_COLOURS[3]) }
    var confirm by remember { mutableStateOf(false) }
    SgDialog(if (existing == null) "New group" else "Group", onDismiss, width = 420.dp) {
        Txt("Groups gather pages inside a notebook. Drag pages into the dashed box on the map, or use the tree.", size = 12.sp, color = Sg.mute)
        Field(name, { name = it.take(40) }, Modifier.fillMaxWidth(), placeholder = "Group name")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NOTEBOOK_COLOURS.forEach { c -> Swatch(c, colour.equals(c, true)) { colour = c } }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (existing != null) SqButton("Delete group", { confirm = true })
            Spacer(Modifier.weight(1f))
            SqButton("Cancel", onDismiss)
            SqButton("Save", { onSave(name.trim().ifBlank { "Group" }, colour); onDismiss() }, accent = true)
        }
    }
    if (confirm && existing != null) {
        ConfirmDialog("Delete ${existing.name}?", "Its pages stay in the notebook, outside any group.", "Delete", { onDelete(existing.id); onDismiss() }, { confirm = false })
    }
}

@Composable
fun FolderDialog(folder: FolderEntity, onRename: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(folder.name) }
    var confirm by remember { mutableStateOf(false) }
    SgDialog("Folder", onDismiss, width = 420.dp) {
        Txt("Drag a notebook into or out of the dashed circle to change its folder.", size = 12.sp, color = Sg.mute)
        Field(name, { name = it.take(40) }, Modifier.fillMaxWidth(), placeholder = "Folder name")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SqButton("Delete folder", { confirm = true })
            Spacer(Modifier.weight(1f))
            SqButton("Cancel", onDismiss)
            SqButton("Save", { onRename(name.trim()); onDismiss() }, accent = true)
        }
    }
    if (confirm) {
        ConfirmDialog("Delete ${folder.name}?", "Its notebooks stay, outside any folder.", "Delete", { onDelete(); onDismiss() }, { confirm = false })
    }
}
