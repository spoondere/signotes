package app.signotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import app.signotes.data.Constellation
import app.signotes.data.suggestConstellationCode
import app.signotes.data.validConstellationCode
import app.signotes.state.AppState

/**
 * The map tabs: one per loaded constellation (code and name; × unloads it), and a ▾ menu listing
 * every constellation to load or switch to, plus New / Edit / Delete.
 */
@Composable
fun ConstellationBar(state: AppState) {
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Constellation?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Constellation?>(null) }
    val loaded = state.loadedIds.mapNotNull { state.constellation(it) }
    val compact = LocalCompact.current

    Row(Modifier.fillMaxWidth().height(34.dp).bottomRule(Sg.soft, 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            for (c in loaded) {
                val on = c.id == state.activeId
                Row(
                    Modifier.height(34.dp).background(if (on) Sg.ink else Sg.bg).border(Sg.border, if (on) Sg.ink else Sg.soft)
                        .clickable { state.switchConstellation(c.id) }.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(c.code, size = 12.sp, weight = FontWeight.Bold, color = if (on) Sg.bg else Sg.ink, maxLines = 1)
                    if (c.isPrivate) Box(Modifier.padding(start = 6.dp)) { IcoLock(if (on) Sg.bg else Sg.mute, state.isLocked(c), 12.dp) }
                    if (!compact) Txt("  ${c.name}", Modifier.widthIn(max = 160.dp), size = 12.sp, color = if (on) Sg.bg else Sg.mute, maxLines = 1)
                    if (loaded.size > 1) {
                        Box(Modifier.fillMaxHeight().width(30.dp).clickable { state.unloadConstellation(c.id) }, contentAlignment = Alignment.Center) {
                            Txt("×", size = 15.sp, color = if (on) Sg.bg else Sg.ink)
                        }
                    } else Box(Modifier.width(12.dp))
                }
            }
        }
        Box {
            Box(
                Modifier.height(34.dp).border(Sg.border, Sg.soft).clickable { menu = !menu }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Txt(if (compact) "✦ ▾" else "Constellations ▾", size = 12.sp, maxLines = 1) }
            if (menu) Popup(offset = IntOffset(0, 40), onDismissRequest = { menu = false }) {
                app.signotes.platform.PenBlock()
                ConstellationMenu(
                    state,
                    onPick = { menu = false; state.switchConstellation(it.id) },
                    onNew = { menu = false; creating = true },
                    onEdit = { menu = false; editing = state.active },
                    onDelete = { menu = false; deleting = state.active },
                    onPrivateClear = { menu = false; state.clearPrivateRequest = state.activeId to null },
                )
            }
        }
    }

    if (creating) ConstellationDialog(state, null) { creating = false }
    editing?.let { c -> ConstellationDialog(state, c) { editing = null } }
    deleting?.let { c ->
        ConfirmDialog(
            "Delete ${c.code} · ${c.name}?",
            "Its ${c.notebookCount} notebook${if (c.notebookCount == 1) "" else "s"} and ${c.pageCount} page${if (c.pageCount == 1) "" else "s"} " +
                "are removed from this device and, through sync, from your other devices. Move anything you want to keep to another constellation first.",
            "Delete",
            { state.deleteConstellation(c.id); deleting = null },
            { deleting = null },
        )
    }
}

/** Every constellation (loaded ones marked), with New, Edit and Delete for the one on screen. */
@Composable
private fun ConstellationMenu(state: AppState, onPick: (Constellation) -> Unit, onNew: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onPrivateClear: () -> Unit) {
    val all = state.constellations.filter { !it.deleted }.sortedWith(compareBy({ !it.isMain }, { it.code }))
    Column(
        Modifier.widthIn(min = 260.dp, max = 340.dp).heightIn(max = 480.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink)
            .verticalScroll(rememberScrollState()),
    ) {
        Txt("Constellations", Modifier.fillMaxWidth().bottomRule(Sg.soft, 1.dp).padding(horizontal = 12.dp, vertical = 8.dp), size = 12.sp, color = Sg.mute)
        for (c in all) ConstellationRow(state, c) { onPick(c) }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Sg.soft))
        MenuRow("New constellation…", onClick = onNew)
        MenuRow("Edit ${state.active.code}…", onClick = onEdit)
        MenuRow("Clear private settings inside ${state.active.code}…") { onPrivateClear() }
        if (!state.active.isMain) MenuRow("Delete ${state.active.code}…", danger = true, onClick = onDelete)
    }
}

@Composable
private fun ConstellationRow(state: AppState, c: Constellation, onClick: () -> Unit) {
    val on = c.id == state.activeId
    val loaded = c.id in state.loadedIds
    Row(
        Modifier.fillMaxWidth().background(if (on) Sg.soft else Sg.bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Txt(c.code, size = 13.sp, weight = FontWeight.Bold, maxLines = 1)
        Column(Modifier.weight(1f)) {
            Txt(c.name, size = 13.sp, maxLines = 1)
            Txt(countsLine(state, c), size = 11.sp, color = Sg.mute, maxLines = 1)
        }
        if (c.isPrivate) PadlockMark(state.isLocked(c))
        if (loaded) Txt(if (on) "open" else "loaded", size = 11.sp, color = Sg.mute)
    }
}

/** New constellation (c == null) or edit one: name and 4-character code. */
@Composable
fun ConstellationDialog(state: AppState, c: Constellation?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(c?.name ?: "") }
    val taken = state.constellationCodes(except = c?.id)
    var code by remember { mutableStateOf(c?.code ?: "") }
    var codeTouched by remember { mutableStateOf(c != null) }
    val shown = if (codeTouched) code else suggestConstellationCode(name.ifBlank { "NEW" }, taken)
    val error = when {
        !validConstellationCode(shown) -> "4 characters: A–Z and 0–9."
        shown in taken -> "$shown is already used by another constellation."
        else -> null
    }
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete && c != null) {
        ConfirmDialog(
            "Delete ${c.code} · ${c.name}?",
            "Its ${c.notebookCount} notebook${if (c.notebookCount == 1) "" else "s"} and ${c.pageCount} page${if (c.pageCount == 1) "" else "s"} " +
                "are removed from this device and, through sync, from your other devices. Move anything you want to keep to another constellation first.",
            "Delete",
            { state.deleteConstellation(c.id); confirmDelete = false; onDismiss() },
            { confirmDelete = false },
        )
        return
    }
    var priv by remember { mutableStateOf(c?.isPrivate ?: false) }
    SgDialog(if (c == null) "New constellation" else "Edit ${c.code}", onDismiss, width = 420.dp) {
        Txt("Name", size = 12.sp, color = Sg.mute)
        Field(name, { name = it.take(60) }, Modifier.fillMaxWidth(), placeholder = "e.g. Work")
        Txt("Code (prefixes page IDs outside the app, e.g. ${shown.ifBlank { "WORK" }}·CW-2612050003)", size = 12.sp, color = Sg.mute)
        Field(shown, { codeTouched = true; code = it.uppercase().filter { ch -> ch in 'A'..'Z' || ch in '0'..'9' }.take(4) }, Modifier.width(140.dp))
        error?.let { Txt(it, size = 12.sp, color = Sg.acc) }
        ToggleRow(
            "Private constellation",
            "Every page in it is encrypted, and opening it asks for the master password. While locked it shows only its code and name. " +
                "Notebooks and pages keep their own private setting when this is turned off.",
            priv, { priv = it }, Modifier.fillMaxWidth(),
        )
        if (c != null) SqButton("Clear private settings inside…", { state.clearPrivateRequest = c.id to null; onDismiss() }, size = 12.sp)
        if (c == null) Txt("A constellation is a separate map with its own notebooks and pages. It opens as a tab above the map, and can be closed to keep the app light.", size = 12.sp, color = Sg.mute)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (c != null && !c.isMain) {
                SqButton("Delete…", { confirmDelete = true })
                Box(Modifier.weight(1f))
            }
            SqButton("Cancel", onDismiss)
            SqButton(if (c == null) "Create" else "Save", {
                if (c == null) state.createConstellation(name.trim(), shown, priv)
                else {
                    state.renameConstellation(c.id, name.trim(), shown)
                    if (priv != c.isPrivate) state.setConstellationPrivate(c.id, priv)
                }
                onDismiss()
            }, selected = true, enabled = error == null && name.isNotBlank())
        }
    }
}

/** Picks the constellation to move a notebook or loose page to, then confirms. */
@Composable
fun MoveToConstellationDialog(state: AppState, what: String, onMove: (Constellation) -> Unit, onDismiss: () -> Unit) {
    var target by remember { mutableStateOf<Constellation?>(null) }
    val others = state.constellations.filter { !it.deleted && it.id != state.activeId }.sortedWith(compareBy({ !it.isMain }, { it.code }))
    val t = target
    if (t == null) {
        SgDialog("Move $what to…", onDismiss, width = 420.dp) {
            if (others.isEmpty()) Txt("There's no other constellation yet. Make one from Constellations ▾ above the map.", color = Sg.mute)
            Column(Modifier.border(Sg.border, Sg.soft)) { for (c in others) ConstellationRow(state, c) { target = c } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SqButton("Cancel", onDismiss) }
        }
    } else {
        ConfirmDialog(
            "Move $what to ${t.code} · ${t.name}?",
            "It leaves ${state.active.code} and goes to ${t.code} with its pages, ink, text and images, on every device after sync. " +
                "If its notebook ID is already used there, it gets a new one. Links to pages that stay behind are kept.",
            "Move",
            { onMove(t); onDismiss() },
            { target = null },
        )
    }
}

/** Asks before loading another constellation to open one of its pages. */
@Composable
fun ConstellationPromptDialog(state: AppState) {
    val (cid, pageId) = state.constellationPrompt ?: return
    val c = state.constellation(cid) ?: run { state.constellationPrompt = null; return }
    val f = state.foreignPages[pageId]
    val title = f?.let { if (it.locked) it.label else "${it.label} “${it.title.ifBlank { "Untitled" }}”" }
        ?: state.prefs.tabTitles[pageId]?.ifBlank { "Untitled" }?.let { "“$it”" } ?: "this page"
    ConfirmDialog(
        "Open $title?",
        "It's in ${c.code} · ${c.name}. Opening it loads the ${c.code} constellation as a map tab" +
            (if (state.isLocked(c)) ", after the master password." else "."),
        "Open",
        { state.confirmConstellationPrompt() },
        { state.constellationPrompt = null },
    )
}

/** Ctrl+K on desktop: type to find a constellation, Enter or click to switch to it. */
@Composable
fun QuickSwitcher(state: AppState, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val list = state.constellations.filter { !it.deleted }.filter {
        q.isBlank() || it.code.contains(q, ignoreCase = true) || it.name.contains(q, ignoreCase = true)
    }.sortedByDescending { it.lastOpened }
    SgDialog("Switch constellation", onDismiss, width = 420.dp) {
        Field(q, { q = it.take(40) }, Modifier.fillMaxWidth().focusRequester(focus), placeholder = "Code or name")
        Column(Modifier.border(Sg.border, Sg.soft).heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            for (c in list) ConstellationRow(state, c) { onDismiss(); state.switchConstellation(c.id) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SqButton("Go", { list.firstOrNull()?.let { onDismiss(); state.switchConstellation(it.id) } }, selected = true, enabled = list.isNotEmpty())
        }
    }
    LaunchedEffect(Unit) { try { focus.requestFocus() } catch (_: Exception) { } }
}

/** Landing page: which constellation New / Open / Map work in. */
@Composable
fun ConstellationPicker(state: AppState) {
    var expanded by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    val c = state.active
    Box {
        SqButton("${c.code} · ${c.name} ▾", { expanded = !expanded }, minHeight = 36.dp, size = 12.sp)
        if (expanded) Popup(offset = IntOffset(0, 42), onDismissRequest = { expanded = false }) {
            app.signotes.platform.PenBlock()
            Column(
                Modifier.widthIn(min = 260.dp, max = 340.dp).heightIn(max = 420.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink)
                    .verticalScroll(rememberScrollState()),
            ) {
                for (x in state.constellations.filter { !it.deleted }.sortedWith(compareBy({ !it.isMain }, { it.code }))) {
                    ConstellationRow(state, x) { expanded = false; state.switchConstellation(x.id) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Sg.soft))
                MenuRow("+ New constellation…") { expanded = false; creating = true }
            }
        }
    }
    if (creating) ConstellationDialog(state, null) { creating = false }
}

/**
 * The constellation catalogue (long-press the Map card): every constellation as a square tile floating
 * on a dotted canvas. Click a tile to switch to it; ✎ (or long-press / right-click) edits it; the dashed
 * tile makes a new one.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ConstellationCatalogue(state: AppState, onOpen: () -> Unit, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<Constellation?>(null) }
    var creating by remember { mutableStateOf(false) }
    val list = state.constellations.filter { !it.deleted }.sortedWith(compareBy({ !it.isMain }, { it.code }))
    val compact = LocalCompact.current
    val tile = if (compact) 140.dp else 184.dp
    val drift = state.prefs.mapDrift
    val clock = androidx.compose.animation.core.rememberInfiniteTransition()
    val t by clock.animateFloat(
        0f, (2 * kotlin.math.PI).toFloat(),
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(9000, easing = androidx.compose.animation.core.LinearEasing)),
    )

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        app.signotes.platform.PenBlock()
        Box(
            Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.9f).background(Sg.canvas).dots().border(Sg.border, Sg.ink),
        ) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Txt("Constellations", Modifier.weight(1f), size = 24.sp, weight = FontWeight.Bold)
                    SqButton("Close", onDismiss)
                }
                Txt("Each constellation is its own map. Click one to open it; ✎ to rename or delete.", size = 12.sp, color = Sg.mute)
            }
            androidx.compose.foundation.layout.FlowRow(
                Modifier.align(Alignment.Center).padding(top = 70.dp, start = 24.dp, end = 24.dp, bottom = 24.dp).verticalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                list.forEachIndexed { i, c ->
                    // A slow wander per tile (off with Map drift off), so they float on the canvas.
                    val dx = if (drift) (kotlin.math.sin(t + i * 1.7f) * 4f) else 0f
                    val dy = if (drift) (kotlin.math.cos(t * 0.8f + i * 2.3f) * 4f) else 0f
                    ConstellationTile(
                        state, c, tile,
                        Modifier.graphicsLayer { translationX = dx * density; translationY = dy * density },
                        onOpen = { state.switchConstellation(c.id); onOpen() },
                        onEdit = { editing = c },
                    )
                }
                // New: a dashed tile.
                Box(
                    Modifier.size(tile).dashedBorder(Sg.mute).clickable { creating = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Txt("+", size = 34.sp, color = Sg.mute)
                        Txt("New constellation", size = 12.sp, color = Sg.mute)
                    }
                }
            }
        }
    }
    if (creating) ConstellationDialog(state, null) { creating = false }
    editing?.let { c -> ConstellationDialog(state, c) { editing = null } }
}

/** One constellation in the catalogue: code box, counts, name; the open one has a heavy frame. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ConstellationTile(state: AppState, c: Constellation, side: androidx.compose.ui.unit.Dp, modifier: Modifier, onOpen: () -> Unit, onEdit: () -> Unit) {
    val on = c.id == state.activeId
    val loaded = c.id in state.loadedIds
    Box(
        modifier.size(side).background(Sg.pageTile).border(if (on) 3.dp else if (Sg.eInk) 2.dp else 1.dp, if (on) Sg.ink else Sg.pageTileLine)
            .onRightClick { onEdit() }
            .combinedClickable(onClick = onOpen, onLongClick = onEdit)
            .padding(12.dp),
    ) {
        Box(Modifier.size(side * 0.3f).border(1.5.dp, Sg.ink), contentAlignment = Alignment.Center) {
            Txt(c.code, size = (side.value * 0.085f).sp, weight = FontWeight.Bold, maxLines = 1)
        }
        if (c.isPrivate) Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp)) { PadlockMark(state.isLocked(c)) }
        Column(Modifier.align(Alignment.TopEnd), horizontalAlignment = Alignment.End) {
            Box(Modifier.size(28.dp).border(1.dp, Sg.pageTileLine).clickable(onClick = onEdit), contentAlignment = Alignment.Center) {
                Txt("✎", size = 13.sp)
            }
        }
        Column(Modifier.align(Alignment.BottomStart)) {
            Txt(countsLine(state, c), size = 11.sp, color = Sg.pageTileMute, maxLines = 1)
            if (on || loaded) Txt(if (on) "open" else "loaded", size = 11.sp, color = Sg.acc, maxLines = 1)
            Txt(c.name, size = (side.value * 0.095f).sp, weight = FontWeight.Bold, color = Sg.pageTileInk, maxLines = 2)
        }
    }
}

/** A dashed 1.5 dp frame (the "new" tile). */
private fun Modifier.dashedBorder(color: androidx.compose.ui.graphics.Color): Modifier = drawBehind {
    val w = 1.5.dp.toPx()
    drawRect(
        color,
        topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
        size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
        style = androidx.compose.ui.graphics.drawscope.Stroke(w, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
    )
}

/** "3 notebooks · 41 pages"; hidden for a private constellation while locked. */
private fun countsLine(state: AppState, c: Constellation): String =
    if (state.isLocked(c)) "Private · locked"
    else "${c.notebookCount} notebook${if (c.notebookCount == 1) "" else "s"} · ${c.pageCount} page${if (c.pageCount == 1) "" else "s"}"

/** A small padlock: closed while locked, open while unlocked. */
@Composable
private fun PadlockMark(locked: Boolean) {
    IcoLock(Sg.mute, locked, 14.dp)
}

/** Confirms "Clear private settings inside…" with how many notebooks and pages it changes. */
@Composable
fun ClearPrivateDialog(state: AppState) {
    val (cid, nbId) = state.clearPrivateRequest ?: return
    val c = state.constellation(cid) ?: run { state.clearPrivateRequest = null; return }
    var counts by remember(cid, nbId) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(cid, nbId) { counts = state.privateInside(cid, nbId) }
    val where = if (nbId != null) (state.notebooks.value.firstOrNull { it.id == nbId }?.let { "${it.code} · ${it.name}" } ?: "this notebook") else "${c.code} · ${c.name}"
    val (n, p) = counts ?: (0 to 0)
    ConfirmDialog(
        "Clear private settings inside $where?",
        if (counts == null) "Counting…"
        else "$n notebook${if (n == 1) "" else "s"} and $p page${if (p == 1) "" else "s"} are marked private. They become plain, and their files are decrypted" +
            (if (c.isPrivate) " (except that the constellation itself stays private, so its pages stay encrypted)." else ".") +
            " This needs the master password.",
        "Clear",
        { state.clearPrivateRequest = null; state.clearPrivateInside(cid, nbId) },
        { state.clearPrivateRequest = null },
    )
}

/** Asks for the password of a protected Signotes file being imported, then imports it. */
@Composable
fun ImportPasswordDialog(state: AppState) {
    val (name, bytes) = state.importPasswordRequest ?: return
    var pw by remember(name) { mutableStateOf("") }
    var error by remember(name) { mutableStateOf<String?>(null) }
    var busy by remember(name) { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun openFile() {
        if (busy || pw.isEmpty()) return
        busy = true
        error = null
        scope.launch {
            val plain = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.signotes.export.Protect.open(bytes, pw) }
            busy = false
            if (plain == null) { error = "That password doesn't open this file."; return@launch }
            state.importPasswordRequest = null
            state.importFile(name, plain)
        }
    }
    SgDialog("Open “$name”", { if (!busy) state.importPasswordRequest = null }, width = 420.dp) {
        Txt("This Signotes file is protected with a password of its own (set when it was exported).", size = 12.sp, color = Sg.mute)
        Field(
            pw, { pw = it; error = null }, Modifier.fillMaxWidth(), placeholder = "File password",
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
            password = true,
        )
        error?.let { Txt(it, size = 12.sp, color = Sg.err) }
        if (busy) Txt("Opening…", size = 12.sp, color = Sg.mute)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            SqButton("Cancel", { if (!busy) state.importPasswordRequest = null })
            SqButton("Import", { openFile() }, accent = true, enabled = !busy && pw.isNotEmpty())
        }
    }
}
