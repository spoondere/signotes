package app.signotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.data.GroupEntity
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.map.MapData
import app.signotes.model.dotDate
import app.signotes.state.AppState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private sealed class TRow(val key: String) {
    class Nb(val nb: NotebookEntity, val count: Int, val last: Long, val open: Boolean) : TRow("nb:${nb.id}")
    class Grp(val g: GroupEntity, val nbId: String, val count: Int) : TRow("g:${g.id}")
    class NoGrp(val nbId: String, val count: Int) : TRow("ng:$nbId")
    class Pg(val p: PageEntity, val indent: Int) : TRow("p:${p.id}")
    class Loose(val count: Int, val open: Boolean) : TRow("loose")
    class Note(val text: String, val id: String) : TRow("note:$id")
}

/**
 * Tree: notebook → group → page, plus "No group" and the XX loose pages. Drag a page by its
 * ⠿ handle onto a notebook, group, "No group" or Loose pages to move it. Holding a dragged page
 * over a closed notebook opens it.
 */
@Composable
fun TreeView(state: AppState, md: MapData, onShowOnMap: (String) -> Unit) {
    val openSet = state.prefs.treeOpen.toSet()
    var filter by remember { mutableStateOf("") }
    val f = filter.trim().lowercase()
    val linkCount = remember(md) {
        val m = HashMap<String, Int>()
        md.links.forEach { m[it.pageA] = (m[it.pageA] ?: 0) + 1; m[it.pageB] = (m[it.pageB] ?: 0) + 1 }
        m
    }

    fun pageHit(p: PageEntity) = f.isEmpty() || p.title.lowercase().contains(f) || (md.ids[p.id] ?: "").lowercase().contains(f) || (!state.isLocked(p) && (p.subheading.lowercase().contains(f) || state.inkTextOf(p).contains(f)))
    fun byId(list: List<PageEntity>) = list.sortedBy { md.ids[it.id] ?: "" }

    val rows = ArrayList<TRow>()
    for (nb in md.notebooks) {
        val pages = md.pagesIn(nb.id)
        val nbHit = f.isNotEmpty() && (nb.name.lowercase().contains(f) || nb.code.lowercase().contains(f))
        val shown = if (nbHit) pages else pages.filter { pageHit(it) }
        if (f.isNotEmpty() && !nbHit && shown.isEmpty()) continue
        val open = nb.id in openSet || f.isNotEmpty()
        rows += TRow.Nb(nb, pages.size, pages.maxOfOrNull { it.updatedAt } ?: nb.updatedAt, open)
        if (!open) continue
        val groups = md.groups.filter { it.notebookId == nb.id }
        for (g in groups) {
            val inG = shown.filter { it.groupId == g.id }
            rows += TRow.Grp(g, nb.id, pages.count { it.groupId == g.id })
            byId(inG).forEach { rows += TRow.Pg(it, 2) }
        }
        val gIds = groups.map { it.id }.toSet()
        val noG = shown.filter { it.groupId == null || it.groupId !in gIds }
        if (groups.isNotEmpty()) rows += TRow.NoGrp(nb.id, noG.size)
        byId(noG).forEach { rows += TRow.Pg(it, if (groups.isNotEmpty()) 2 else 1) }
        if (pages.isEmpty()) rows += TRow.Note("No pages yet", nb.id)
    }
    val loose = md.pagesIn(null).filter { pageHit(it) }
    if (loose.isNotEmpty() || f.isEmpty()) {
        val open = "loose" in openSet || f.isNotEmpty()
        rows += TRow.Loose(md.pagesIn(null).size, open)
        if (open) byId(loose).forEach { rows += TRow.Pg(it, 1) }
    }

    // ---- drag state ----
    val bounds = remember { HashMap<String, Rect>() }
    var dragPage by remember { mutableStateOf<PageEntity?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    var target by remember { mutableStateOf<String?>(null) }
    var rootPos by remember { mutableStateOf(Offset.Zero) }

    fun findTarget(pos: Offset): String? = bounds.entries.firstOrNull { it.value.contains(pos) }?.key

    fun drop(p: PageEntity, t: String) {
        when {
            t.startsWith("nb:") -> state.movePageTo(p.id, t.removePrefix("nb:"), null)
            t.startsWith("ng:") -> state.movePageTo(p.id, t.removePrefix("ng:"), null)
            t.startsWith("g:") -> {
                val g = md.groupById[t.removePrefix("g:")]
                if (g != null) state.movePageTo(p.id, g.notebookId, g.id)
            }
            t == "loose" -> state.movePageToNotebook(p.id, null)
        }
    }

    fun toggle(key: String) = state.updatePrefs {
        it.copy(treeOpen = if (key in it.treeOpen) it.treeOpen - key else it.treeOpen + key)
    }

    // Holding a dragged page over a closed notebook (or Loose pages) opens it.
    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        val key = when {
            t.startsWith("nb:") -> t.removePrefix("nb:")
            t == "loose" -> "loose"
            else -> return@LaunchedEffect
        }
        if (key in state.prefs.treeOpen) return@LaunchedEffect
        delay(700)
        if (dragPage != null && target == t) toggle(key)
    }

    val handleDrag: (PageEntity, Array<LayoutCoordinates?>) -> Modifier = { p, coords ->
        Modifier.pointerInput(p.id) {
            detectDragGestures(
                onDragStart = { off ->
                    dragPage = p
                    val c = coords[0]
                    dragPos = if (c != null && c.isAttached) c.localToRoot(off) else off
                    target = null
                },
                onDrag = { ch, amount ->
                    ch.consume()
                    dragPos += amount
                    target = findTarget(dragPos)
                },
                onDragEnd = {
                    val t = target
                    dragPage?.let { dp -> if (t != null) drop(dp, t) }
                    dragPage = null; target = null
                },
                onDragCancel = { dragPage = null; target = null },
            )
        }
    }

    Box(Modifier.fillMaxSize().background(Sg.canvas).onGloballyPositioned { rootPos = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(filter, { filter = it.take(60) }, Modifier.width(280.dp), placeholder = "Filter the tree", size = 13.sp)
                Txt("Drag a page by ⠿ onto a notebook, group, No group or Loose pages to move it.", Modifier.padding(start = 14.dp), size = 12.sp, color = Sg.mute)
            }
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize().middleDragScroll(listState), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp)) {
                items(rows, key = { it.key }) { row ->
                    val isTarget = target == row.key && dragPage != null
                    val targetMod = Modifier.border(if (isTarget) 3.dp else 0.dp, if (isTarget) Sg.acc else Sg.canvas)
                    when (row) {
                        is TRow.Nb -> TargetRow(row.key, bounds) {
                            NbLine(row, targetMod, state.isLocked(row.nb), onToggle = { toggle(row.nb.id) }, onMap = { onShowOnMap(row.nb.id) },
                                onExport = { state.exportRequest = app.signotes.state.ExportTarget.Notebook(row.nb.id) })
                        }
                        is TRow.Grp -> TargetRow(row.key, bounds) {
                            Row(
                                Modifier.fillMaxWidth().then(targetMod).padding(start = 40.dp, top = 8.dp, bottom = 4.dp, end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(12.dp).background(parseHex(row.g.colour) ?: Sg.mute))
                                Txt(row.g.name, Modifier.padding(start = 8.dp), weight = FontWeight.Bold, size = 14.sp, maxLines = 1)
                                Txt("${row.count} page${if (row.count == 1) "" else "s"}", Modifier.padding(start = 10.dp), size = 12.sp, color = Sg.mute)
                            }
                        }
                        is TRow.NoGrp -> TargetRow(row.key, bounds) {
                            Row(Modifier.fillMaxWidth().then(targetMod).padding(start = 40.dp, top = 8.dp, bottom = 4.dp, end = 8.dp)) {
                                Txt("No group", size = 13.sp, color = Sg.mute, weight = FontWeight.Medium)
                                Txt("${row.count}", Modifier.padding(start = 10.dp), size = 12.sp, color = Sg.mute)
                            }
                        }
                        is TRow.Loose -> TargetRow(row.key, bounds) {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 14.dp).then(targetMod).border(2.dp, Sg.ink).clickable { toggle("loose") }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Txt(if (row.open) "▾" else "▸", Modifier.width(20.dp))
                                Box(Modifier.size(40.dp).border(2.dp, Sg.ink), contentAlignment = Alignment.Center) { Txt("XX", weight = FontWeight.Bold) }
                                Txt("Loose pages", Modifier.padding(start = 12.dp).weight(1f), weight = FontWeight.Bold, size = 16.sp)
                                Txt("${row.count.toString().padStart(2, '0')} pages", size = 12.sp, color = Sg.mute)
                            }
                        }
                        is TRow.Pg -> {
                            val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
                            val nbCol = md.nbById[row.p.notebookId ?: ""]?.colour ?: "#0A0A0A"
                            Row(
                                Modifier.fillMaxWidth().height(44.dp).background(if (dragPage?.id == row.p.id) Sg.soft else Sg.canvas)
                                    .clickable { state.openPage(row.p.id) }.bottomRule(Sg.soft, 1.dp)
                                    .padding(start = (20 + row.indent * 20).dp, end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(36.dp).onGloballyPositioned { coords[0] = it }.then(handleDrag(row.p, coords)),
                                    contentAlignment = Alignment.Center,
                                ) { Txt("⠿", size = 18.sp, color = Sg.mute) }
                                Box(Modifier.size(10.dp).background(parseHex(nbCol) ?: Sg.ink))
                                Txt(md.ids[row.p.id] ?: "", Modifier.padding(start = 8.dp).width(if (LocalCompact.current) 104.dp else 128.dp), size = if (LocalCompact.current) 10.sp else 12.sp, color = Sg.mute, maxLines = 1)
                                Txt(row.p.title.ifBlank { "Untitled" }, Modifier.weight(1f), weight = FontWeight.Medium, maxLines = 1)
                                if (state.isPrivate(row.p)) Box(Modifier.padding(horizontal = 8.dp)) { IcoLock(Sg.ink, state.isLocked(row.p)) }
                                val lc = linkCount[row.p.id] ?: 0
                                if (lc > 0) Txt("↔ $lc", Modifier.padding(horizontal = 8.dp), size = 12.sp, color = Sg.mute)
                                if (!LocalCompact.current) Txt(dotDate(row.p.pageDate), size = 12.sp, color = Sg.mute)
                            }
                        }
                        is TRow.Note -> Txt(row.text, Modifier.padding(start = 64.dp, top = 6.dp, bottom = 6.dp), size = 12.sp, color = Sg.mute)
                    }
                }
            }
        }

        // the page being dragged follows the finger
        dragPage?.let { p ->
            val local = dragPos - rootPos
            Box(
                Modifier.offset { IntOffset(local.x.roundToInt() + 12, local.y.roundToInt() - 20) }
                    .widthIn(max = 280.dp).hardShadow(4.dp).background(Sg.bg).border(2.dp, Sg.acc).padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Txt("${md.ids[p.id] ?: ""}  ${p.title.ifBlank { "Untitled" }}", size = 13.sp, weight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/** Records where a drop-target row is on screen while it is visible. */
@Composable
private fun TargetRow(key: String, bounds: HashMap<String, Rect>, content: @Composable () -> Unit) {
    DisposableEffect(key) { onDispose { bounds.remove(key) } }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { bounds[key] = it.boundsInRoot() }) { content() }
}

@Composable
private fun NbLine(row: TRow.Nb, targetMod: Modifier, locked: Boolean, onToggle: () -> Unit, onMap: () -> Unit, onExport: () -> Unit) {
    val nb = row.nb
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp).then(targetMod).border(2.dp, Sg.ink).clickable(onClick = onToggle).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(if (row.open) "▾" else "▸", Modifier.width(20.dp))
        Box(Modifier.size(40.dp).border(2.dp, Sg.ink), contentAlignment = Alignment.Center) { Txt(nb.code, weight = FontWeight.Bold) }
        Box(Modifier.padding(start = 10.dp).size(12.dp).background(parseHex(nb.colour) ?: Sg.mute).border(1.dp, Sg.ink))
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(nb.name, Modifier.weight(1f, fill = false), weight = FontWeight.Bold, size = 16.sp, maxLines = 1)
                if (nb.isPrivate) Box(Modifier.padding(start = 8.dp)) { IcoLock(Sg.ink, locked) }
            }
            if (nb.subheading.isNotBlank()) Txt(nb.subheading, size = 12.sp, color = Sg.mute, maxLines = 1)
        }
        // Phone: just the page count and the Map button.
        val compact = LocalCompact.current
        Column(horizontalAlignment = Alignment.End) {
            Txt("${row.count.toString().padStart(2, '0')} page${if (row.count == 1) "" else "s"}", size = 12.sp, color = Sg.mute)
            if (!compact) Txt("edited ${dotDate(row.last)}", size = 12.sp, color = Sg.mute)
        }
        Spacer(Modifier.width(10.dp))
        if (!compact) {
            SqButton("Export", onExport, minHeight = 34.dp, size = 12.sp)
            Spacer(Modifier.width(6.dp))
        }
        SqButton("Map", onMap, minHeight = 34.dp, size = 12.sp)
    }
}
