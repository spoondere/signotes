package app.signotes.ui

import androidx.compose.ui.layout.onSizeChanged
import app.signotes.platform.penExclude
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.data.PageEntity
import app.signotes.model.LOOSE_CODE
import app.signotes.model.Paper
import app.signotes.model.Tool
import app.signotes.model.dotDateTime
import app.signotes.model.parseDotDateTime
import app.signotes.state.AppState
import app.signotes.state.ExportTarget
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import app.signotes.data.LinkEntity
import app.signotes.model.TextBox
import app.signotes.platform.Crypto
import app.signotes.platform.Platform
import androidx.compose.ui.unit.Dp
import app.signotes.platform.imagePickerAvailable
import app.signotes.platform.rememberImagePicker
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import app.signotes.model.PAGE_W
import app.signotes.state.MAX_ZOOM
import app.signotes.state.MIN_ZOOM
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.Key
import androidx.compose.runtime.DisposableEffect
import kotlin.math.min
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.AnimatedVisibility

/**
 * Page view, from the PAGE view sketch: back arrow, title and subheading, a short menu,
 * notebook code / page ID / date on the right, tool buttons, then the tab strip and the page.
 */
@OptIn(ExperimentalResourceApi::class)
@Composable
fun PageScreen(state: AppState, data: LibraryData, pageId: String) {
    val page = data.pageById[pageId]
    val editor = state.editor(pageId)

    if (page == null || editor.missing) {
        Column(Modifier.fillMaxSize().background(Sg.bg).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Txt(if (editor.missing) "This page was deleted." else "Opening…", color = Sg.mute)
            if (editor.missing) SqButton("Close tab", { state.closeTab(pageId) })
        }
        return
    }

    if (state.isLocked(page) || editor.locked) {
        LockedPage(state, data, page)
        return
    }

    val nb = data.notebook(page.notebookId)
    var mode by remember { mutableStateOf(PageTool.Draw) }
    // The tool panel opens only when asked (tap the active tool again) and hides when you start writing.
    var paneOpen by remember { mutableStateOf(false) }
    var clearMenu by remember { mutableStateOf(false) }
    var pageDialog by remember { mutableStateOf(false) }
    var dateDialog by remember { mutableStateOf(false) }
    var linkDialog by remember { mutableStateOf(false) }
    var insertMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    // Right-click menu on the page (desktop): where it was opened, on screen and on the page.
    var pageMenu by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    // Eraser is its own tool on the ribbon; on the canvas it's drawing with the eraser.
    val tool = if (mode == PageTool.Erase) Tool.Eraser else state.drawTool()
    val canvasMode = if (mode == PageTool.Erase) PageTool.Draw else mode
    var pageAreaW by remember { mutableStateOf(0f) }
    val paper = app.signotes.model.PaperSpec.parse(page.paper)
    val links by state.links.collectAsState()
    val linkCount = links.count { it.pageA == page.id || it.pageB == page.id }
    val scope = rememberCoroutineScope()

    // Leaving a tool finishes what it was doing.
    LaunchedEffect(mode, page.id) {
        if (mode != PageTool.Text) editor.endTextEdit()
        if (mode != PageTool.Select && mode != PageTool.Lasso) editor.clearSelection()
    }

    val pickImage = rememberImagePicker { bytes, ext ->
        scope.launch {
            try {
                val bmp = bytes.decodeToImageBitmap()
                // A private page's images are stored encrypted.
                val asset = state.repo.putAsset(bytes, ext, state.repo.pagePrivate(page.id))
                // In the middle of what's on screen (sideways too, when zoomed in).
                editor.addImage(asset, bmp.width, bmp.height, editor.scrollX + PAGE_W / editor.zoom / 2f, editor.scrollY + 420f / editor.zoom)
                mode = PageTool.Select
            } catch (_: Exception) {
                // not an image we can read; nothing is inserted
            }
        }
    }

    fun pick(m: PageTool) {
        // A new tool keeps the panel as it is; tapping the active tool again opens or closes it.
        if (mode == m && m != PageTool.Hand) paneOpen = !paneOpen else mode = m
    }

    // Keyboard shortcuts for this page (see Keys.kt for the full list).
    DisposableEffect(state, editor) {
        state.pageKeys = pk@{ e, ctrl, typing ->
            fun use(m: PageTool) { mode = m }
            fun useTool(t: Tool) { state.updatePrefs { it.copy(tool = t.code) }; use(PageTool.Draw) }
            fun zoomBy(f: Float) { editor.zoomCmd = (editor.zoom * f).coerceIn(MIN_ZOOM, MAX_ZOOM) }
            when {
                ctrl && !typing && e.key == Key.Z && !e.isShiftPressed -> { editor.undo(); true }
                ctrl && !typing && (e.key == Key.Y || (e.key == Key.Z && e.isShiftPressed)) -> { editor.redo(); true }
                ctrl && (e.key == Key.Equals || e.key == Key.Plus || e.key == Key.NumPadAdd) -> { zoomBy(1.25f); true }
                ctrl && (e.key == Key.Minus || e.key == Key.NumPadSubtract) -> { zoomBy(1f / 1.25f); true }
                ctrl && (e.key == Key.Zero || e.key == Key.NumPad0) -> { editor.zoomCmd = 1f; true }
                // Text formatting: the selected text while typing, else the selected text boxes.
                ctrl && !e.isAltPressed && editor.hasTextTarget && e.key in FORMAT_KEYS -> {
                    when {
                        e.key == Key.B -> { val on = editor.targetAll { it.bold } == true; editor.styleText { it.copy(bold = !on) } }
                        e.key == Key.I -> { val on = editor.targetAll { it.italic } == true; editor.styleText { it.copy(italic = !on) } }
                        e.key == Key.U -> { val on = editor.targetAll { it.underline } == true; editor.styleText { it.copy(underline = !on) } }
                        e.key == Key.X && e.isShiftPressed -> { val on = editor.targetAll { it.strike } == true; editor.styleText { it.copy(strike = !on) } }
                        e.key == Key.RightBracket || (e.key == Key.Period && e.isShiftPressed) -> editor.styleText { it.copy(size = (it.size * 1.15f).coerceAtMost(160f)) }
                        e.key == Key.LeftBracket || (e.key == Key.Comma && e.isShiftPressed) -> editor.styleText { it.copy(size = (it.size / 1.15f).coerceAtLeast(8f)) }
                        else -> return@pk false
                    }
                    true
                }
                ctrl || typing || e.isAltPressed -> false
                e.key == Key.Escape -> { editor.clearSelection(); editor.endTextEdit(); true }
                (e.key == Key.Delete || e.key == Key.Backspace) && editor.selection.isNotEmpty() -> { editor.deleteSelection(); true }
                // B draw (again: pen) · W lasso · V select · P hand · T text (edits a lone selected text box)
                e.key == Key.B -> { if (mode == PageTool.Draw) useTool(Tool.Pen) else use(PageTool.Draw); true }
                e.key == Key.W -> { use(PageTool.Lasso); true }
                e.key == Key.V -> { use(PageTool.Select); true }
                e.key == Key.P -> { use(PageTool.Hand); true }
                e.key == Key.T -> {
                    val one = editor.selectedTexts.singleOrNull()?.takeIf { editor.selection.size == 1 }
                    use(PageTool.Text)
                    if (one != null) editor.beginEditText(one.id)
                    true
                }
                e.key == Key.D -> { use(PageTool.Draw); true }
                e.key == Key.L -> { use(PageTool.Lasso); true }
                e.key == Key.S -> { use(PageTool.Select); true }
                e.key == Key.H -> { use(PageTool.Hand); true }
                e.key == Key.N -> { useTool(Tool.Pencil); true }
                e.key == Key.M -> { useTool(Tool.Marker); true }
                e.key == Key.I -> { useTool(Tool.Highlighter); true }
                e.key == Key.E -> { use(PageTool.Erase); true }
                e.key == Key.F -> { useTool(Tool.Fill); true }
                else -> false
            }
        }
        onDispose { state.pageKeys = null }
    }

    val compact = LocalCompact.current
    // Touch devices (Android, iOS) or a phone-width window: undo, redo and zoom sit at the top of the page.
    val topControls = compact || Platform.name != "Desktop"
    Column(Modifier.fillMaxSize().background(Sg.bg)) {
        if (compact) {
            // ---- phone header: title row with tabs and a menu; subheading and save state; tools ----
            Column(Modifier.fillMaxWidth().bottomRule().padding(horizontal = 6.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(40.dp, 36.dp).clickable { state.backFromPage() }, contentAlignment = Alignment.Center) { IcoBack(Sg.ink) }
                    key(page.id) {
                        var title by remember { mutableStateOf(page.title) }
                        Field(title, {
                            title = it.take(120)
                            state.patchPage(page.id) { it.copy(title = title) }
                        }, Modifier.weight(1f), placeholder = "Untitled page", size = 18.sp, weight = FontWeight.Bold, bordered = false)
                    }
                    TabsMenu(state, data.pageById, pageId)
                    val more = buildList<MenuItem> {
                        add("New page" to { state.newPage(page.notebookId) })
                        if (imagePickerAvailable) add("Insert image…" to { pickImage() })
                        add("Insert text box" to { mode = PageTool.Text })
                        add((if (linkCount > 0) "Links ($linkCount)…" else "Link…") to { linkDialog = true })
                        add("Page details…" to { pageDialog = true })
                        add("Page date…" to { dateDialog = true })
                        add("Export…" to { state.exportRequest = ExportTarget.Page(page.id) })
                        add("Clear page…" to { confirmClear = true })
                        add("Delete page…" to { confirmDelete = true })
                        if (state.hasPassword) add((if (state.unlocked) "Lock private pages" else "Unlock private pages") to { if (state.unlocked) state.lock() else state.withUnlock { } })
                        add("Settings" to { state.settingsOpen = true })
                    }
                    MenuButton("More ▾", more)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    key(page.id) {
                        var sub by remember { mutableStateOf(page.subheading) }
                        Field(sub, {
                            sub = it.take(120)
                            state.patchPage(page.id) { it.copy(subheading = sub) }
                        }, Modifier.weight(1f).padding(start = 44.dp), placeholder = "Add a subheading", size = 12.sp, bordered = false) // 40dp back button + 4dp gap: lines up with the title
                    }
                    StatusField(state, compact = true)
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconSq({ pick(PageTool.Draw) }, selected = mode == PageTool.Draw, side = 42.dp) { IcoPen(it) }
                    IconSq({ pick(PageTool.Erase) }, selected = mode == PageTool.Erase, side = 42.dp) { IcoEraser(it) }
                    IconSq({ pick(PageTool.Lasso) }, selected = mode == PageTool.Lasso, side = 42.dp) { IcoLasso(it) }
                    IconSq({ pick(PageTool.Select) }, selected = mode == PageTool.Select, side = 42.dp) { IcoSelect(it) }
                    IconSq({ pick(PageTool.Hand) }, selected = mode == PageTool.Hand, side = 42.dp) { IcoHand(it) }
                    IconSq({ pick(PageTool.Text) }, selected = mode == PageTool.Text, side = 42.dp) { IcoText(it) }
                    if (mode == PageTool.Draw || mode == PageTool.Erase) {
                        Spacer(Modifier.width(8.dp))
                        QuickInk(state, tool, compact = true)
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        CopyId(state, data.ids[page.id] ?: "", 11.sp) { Txt("${nb?.code ?: LOOSE_CODE}  ${if (it) "Copied" else data.ids[page.id] ?: ""}", size = 11.sp, color = if (it) Sg.acc else Sg.mute, maxLines = 1) }
                        Txt(dotDateTime(page.pageDate), Modifier.clickable { dateDialog = true }, size = 11.sp, color = Sg.mute)
                    }
                }
            }
        } else {
        // ---- header ----
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(48.dp, 36.dp).clickable { state.backFromPage() }, contentAlignment = Alignment.Center) { IcoBack(Sg.ink) }
                    SqButton("New", { state.newPage(page.notebookId) }, minHeight = 32.dp, size = 12.sp)
                    Box {
                        SqButton("Insert ▾", { insertMenu = !insertMenu }, minHeight = 32.dp, size = 12.sp)
                        if (insertMenu) {
                            Popup(offset = IntOffset(0, 40), onDismissRequest = { insertMenu = false }) {
                                app.signotes.platform.PenBlock()
                                Column(Modifier.widthIn(min = 180.dp, max = 260.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink)) {
                                    if (imagePickerAvailable) {
                                        Txt("Image…", Modifier.fillMaxWidth().clickable { insertMenu = false; pickImage() }.padding(12.dp))
                                    }
                                    Txt("Text box", Modifier.fillMaxWidth().clickable { insertMenu = false; mode = PageTool.Text }.padding(12.dp))
                                }
                            }
                        }
                    }
                    SqButton(if (linkCount > 0) "Link ($linkCount)" else "Link", { linkDialog = true }, minHeight = 32.dp, size = 12.sp)
                    SqButton("Page", { pageDialog = true }, minHeight = 32.dp, size = 12.sp)
                    SqButton("Export", { state.exportRequest = ExportTarget.Page(page.id) }, minHeight = 32.dp, size = 12.sp)
                    // Clear: tap clears; long-press (or right-click) offers Clear page or Delete page.
                    Box {
                        SqButton("Clear", { if (!editor.isEmpty) confirmClear = true else clearMenu = true }, minHeight = 32.dp, size = 12.sp, onLongClick = { clearMenu = true })
                        if (clearMenu) {
                            Popup(offset = IntOffset(0, 40), onDismissRequest = { clearMenu = false }) {
                                app.signotes.platform.PenBlock()
                                Column(Modifier.widthIn(min = 180.dp, max = 260.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink)) {
                                    if (!editor.isEmpty) MenuRow("Clear page…") { clearMenu = false; confirmClear = true }
                                    MenuRow("Delete page…", danger = true) { clearMenu = false; confirmDelete = true }
                                }
                            }
                        }
                    }
                    SqButton("Settings", { state.settingsOpen = true }, minHeight = 32.dp, size = 12.sp)
                    if (state.hasPassword) LockButton(state, 32.dp, 12.sp)
                }
                key(page.id) {
                    var title by remember { mutableStateOf(page.title) }
                    var sub by remember { mutableStateOf(page.subheading) }
                    Field(title, {
                        title = it.take(120)
                        state.patchPage(page.id) { it.copy(title = title) }
                    }, Modifier.fillMaxWidth().padding(top = 8.dp), placeholder = "Untitled page", size = 26.sp, weight = FontWeight.Bold, bordered = false)
                    Field(sub, {
                        sub = it.take(120)
                        state.patchPage(page.id) { it.copy(subheading = sub) }
                    }, Modifier.fillMaxWidth().padding(top = 2.dp), placeholder = "Add a subheading", size = 14.sp, bordered = false)
                }
            }
            Column(Modifier.padding(horizontal = 14.dp), horizontalAlignment = Alignment.End) {
                StatusField(state)
                Txt(nb?.code ?: LOOSE_CODE, size = 26.sp, weight = FontWeight.Bold)
                CopyId(state, data.ids[page.id] ?: "", 13.sp) { Txt(if (it) "Copied" else data.ids[page.id] ?: "", size = 13.sp, color = if (it) Sg.acc else Sg.mute) }
                Txt(dotDateTime(page.pageDate), Modifier.clickable { dateDialog = true }, size = 13.sp, color = Sg.mute)
            }
            Box(Modifier.width(1.5.dp).height(96.dp).background(Sg.ink))
            // Quick colours and sizes for Draw and Eraser (fine control stays in the panel).
            if (mode == PageTool.Draw || mode == PageTool.Erase) {
                Box(Modifier.padding(start = 14.dp)) { QuickInk(state, tool, compact = false) }
            }
            Row(Modifier.padding(start = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToolButton("Draw", mode == PageTool.Draw, { pick(PageTool.Draw) }) { IcoPen(it) }
                ToolButton("Eraser", mode == PageTool.Erase, { pick(PageTool.Erase) }) { IcoEraser(it) }
                ToolButton("Lasso", mode == PageTool.Lasso, { pick(PageTool.Lasso) }) { IcoLasso(it) }
                ToolButton("Select", mode == PageTool.Select, { pick(PageTool.Select) }) { IcoSelect(it) }
                ToolButton("Hand", mode == PageTool.Hand, { pick(PageTool.Hand) }) { IcoHand(it) }
                ToolButton("Text", mode == PageTool.Text, { pick(PageTool.Text) }) { IcoText(it) }
            }
        }

        // ---- tab strip ----
        Row(Modifier.fillMaxWidth().height(36.dp).bottomRule(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                state.prefs.tabs.forEach { id ->
                    val pg = data.pageById[id]
                    PageTab(state.tabLabel(id, pg), id == pageId, { state.openPage(id) }, { state.closeTab(id) }, 36.dp,
                        lock = pg?.takeIf { state.isPrivate(it) }?.let { state.isLocked(it) }, dim = state.tabElsewhere(id))
                }
            }
            Box(Modifier.fillMaxHeight().border(Sg.border, Sg.ink).clickable { state.closeAllTabs() }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Txt("Close all tabs", size = 12.sp)
            }
        }
        }

        // ---- page ----
        Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { pageAreaW = it.width.toFloat() }) {
            Row(Modifier.fillMaxSize()) {
                key(page.id) {
                    InkCanvas(
                        editor = editor,
                        paper = paper,
                        mode = canvasMode,
                        tool = tool,
                        color = if (mode == PageTool.Text) state.textColor else state.inkColorFor(tool),
                        width = state.widthFor(tool),
                        pressureOn = state.prefs.pressure,
                        stylusOnly = state.prefs.stylusOnly,
                        highlightOverlap = state.prefs.highlighterOverlap,
                        lassoMode = LassoMode.of(state.prefs.lassoMode),
                        newText = state.prefs.let { p ->
                            TextBox("", 0f, 0f, 0f, p.textSize, state.textColor, "", p.textFont, p.textBold, p.textItalic, p.textUnderline, p.textStrike)
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onContextMenu = { screen, at -> pageMenu = screen to at },
                        fitWidth = pageAreaW,
                        onInk = { if (paneOpen) paneOpen = false },
                        zoomChip = !topControls,
                    )
                }
                // The tool panel slides in from the right (and out again).
                val paneMode = if (mode == PageTool.Hand) PageTool.Draw else mode
                AnimatedVisibility(
                    visible = !compact && paneOpen && mode != PageTool.Hand,
                    enter = slideInHorizontally(tween(220)) { it } + fadeIn(tween(180)),
                    exit = slideOutHorizontally(tween(200)) { it } + fadeOut(tween(160)),
                ) {
                    ToolPane(state, editor, paneMode, paper, onPaper = { pp -> state.patchPage(page.id) { it.copy(paper = pp.encode()) } }, onClose = { paneOpen = false })
                }
            }
            if (compact) {
                // Phone: the tool panel is a bottom sheet over the page (slides up); a small tab brings it back.
                val paneMode = if (mode == PageTool.Hand) PageTool.Draw else mode
                SlideUpSheet(paneOpen && mode != PageTool.Hand, Modifier.align(Alignment.BottomCenter).penExclude()) {
                    ToolPane(
                        state, editor, paneMode, paper, onPaper = { pp -> state.patchPage(page.id) { it.copy(paper = pp.encode()) } },
                        onClose = { paneOpen = false }, sheet = true,
                    )
                }
                if (!paneOpen && mode != PageTool.Hand) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(10.dp).penExclude().background(Sg.bg).border(Sg.border, Sg.ink).clickable { paneOpen = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                    ) { Txt("${mode.label} ▴", size = 12.sp) }
                }
            } else if (!paneOpen && mode != PageTool.Hand) {
                Box(
                    Modifier.align(Alignment.CenterEnd).size(28.dp, 96.dp).penExclude().background(Sg.bg).border(Sg.border, Sg.ink).clickable { paneOpen = true },
                    contentAlignment = Alignment.Center,
                ) { Txt("‹", size = 16.sp) }
            }
            if (topControls) {
                // Phones and tablets: undo and redo at the top of the page, away from a resting palm;
                // zoom at the top right (tap the % for page width).
                val side = if (compact) 38.dp else 42.dp
                Row(Modifier.align(Alignment.TopStart).padding(8.dp).penExclude(), verticalAlignment = Alignment.CenterVertically) {
                    IconSq({ editor.undo() }, enabled = editor.canUndo, side = side) { IcoUndo(it) }
                    IconSq({ editor.redo() }, enabled = editor.canRedo, side = side) { IcoRedo(it) }
                }
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).penExclude()) { ZoomControls(editor, side, compact) }
            } else Row(Modifier.align(Alignment.BottomStart).padding(12.dp).penExclude(), verticalAlignment = Alignment.CenterVertically) {
                IconSq({ editor.undo() }, enabled = editor.canUndo, side = 46.dp) { IcoUndo(it) }
                IconSq({ editor.redo() }, enabled = editor.canRedo, side = 46.dp) { IcoRedo(it) }
                Spacer(Modifier.width(10.dp))
                ZoomControls(editor)
            }
            pageMenu?.let { (screen, at) ->
                val items = buildList<MenuItem> {
                    if (editor.canUndo) add("Undo" to { editor.undo() })
                    if (editor.canRedo) add("Redo" to { editor.redo() })
                    if (editor.selection.isNotEmpty()) {
                        add("Duplicate selection" to { editor.duplicateSelection() })
                        add("Delete selection" to { editor.deleteSelection() })
                    }
                    add("Text box here" to {
                        val p = state.prefs
                        val template = TextBox("", 0f, 0f, 0f, p.textSize, state.textColor, "", p.textFont, p.textBold, p.textItalic, p.textUnderline, p.textStrike)
                        val w = min(620f, PAGE_W - at.x - 20f).coerceAtLeast(160f)
                        mode = PageTool.Text
                        editor.beginNewText(at.x.coerceAtMost(PAGE_W - w - 10f), at.y - p.textSize * 0.6f, w, template)
                    })
                    if (imagePickerAvailable) add("Insert image…" to { pickImage() })
                    if (!editor.isEmpty) add("Clear page…" to { confirmClear = true })
                    add("Page details…" to { pageDialog = true })
                    add("Export page…" to { state.exportRequest = ExportTarget.Page(page.id) })
                }
                Popup(offset = IntOffset(screen.x.toInt() + 4, screen.y.toInt() + 4), onDismissRequest = { pageMenu = null }) {
                    app.signotes.platform.PenBlock()
                    // A compact menu (as on the map), not a full-width sheet.
                    Column(Modifier.widthIn(min = 200.dp, max = 280.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink)) {
                        items.forEach { (label, act) -> MenuRow(label, danger = label.startsWith("Clear")) { pageMenu = null; act() } }
                    }
                }
            }
        }
    }

    if (pageDialog) PageDialog(state, data, page) { pageDialog = false }
    if (linkDialog) LinkDialog(state, data, page, links) { linkDialog = false }
    if (dateDialog) DateDialog(page, { ms -> state.patchPage(page.id) { it.copy(pageDate = ms) } }) { dateDialog = false }
    if (confirmClear) {
        ConfirmDialog(
            "Clear this page?",
            "Removes all ink, text boxes and images from “${page.title.ifBlank { "Untitled" }}”. The title, date and links stay. Undo brings it all back while the page is open.",
            "Clear page",
            onConfirm = { confirmClear = false; editor.clearPage() },
            onDismiss = { confirmClear = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            "Delete this page?",
            "“${page.title.ifBlank { "Untitled" }}” will be removed from this device. (It is kept as a tombstone so the delete can sync later.)",
            "Delete",
            onConfirm = { state.deletePage(page) },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** A private page while locked: title only, and a way to unlock. */
@Composable
private fun LockedPage(state: AppState, data: LibraryData, page: PageEntity) {
    Column(Modifier.fillMaxSize().background(Sg.bg)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(48.dp, 36.dp).clickable { state.backFromPage() }, contentAlignment = Alignment.Center) { IcoBack(Sg.ink) }
            Txt(page.title.ifBlank { "Untitled" }, Modifier.weight(1f), size = 26.sp, weight = FontWeight.Bold, maxLines = 1)
            Txt(data.ids[page.id] ?: "", size = 13.sp, color = Sg.mute)
        }
        Row(Modifier.fillMaxWidth().height(36.dp).bottomRule(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                state.prefs.tabs.forEach { id ->
                    val pg = data.pageById[id]
                    PageTab(state.tabLabel(id, pg), id == page.id, { state.openPage(id) }, { state.closeTab(id) }, 36.dp,
                        lock = pg?.takeIf { state.isPrivate(it) }?.let { state.isLocked(it) }, dim = state.tabElsewhere(id))
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).dots(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        ) {
            IcoLock(Sg.ink, true, 48.dp)
            Txt("This page is private.", weight = FontWeight.Bold, size = 18.sp)
            Txt("Unlock with your master password to open it.", size = 13.sp, color = Sg.mute)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SqButton("Close tab", { state.closeTab(page.id) })
                SqButton("Unlock", { state.withUnlock { } }, accent = true)
            }
        }
    }
}

@Composable
private fun ToolButton(label: String, selected: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconSq(onClick, selected = selected, side = 54.dp) { icon(it) }
        Txt(label, size = 10.sp, color = if (selected) Sg.ink else Sg.mute)
    }
}

/** Review links, open or unlink them, link an existing page or a new one. */
@Composable
private fun LinkDialog(state: AppState, data: LibraryData, page: PageEntity, links: List<LinkEntity>, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val otherIds = links.mapNotNull { l ->
        when (page.id) {
            l.pageA -> l.pageB
            l.pageB -> l.pageA
            else -> null
        }
    }
    val linked = otherIds.mapNotNull { data.pageById[it] }
    // Links into other constellations.
    val foreign = otherIds.filter { it !in data.pageById }.mapNotNull { state.foreignPages[it] }
    SgDialog("Links", onDismiss, width = 520.dp) {
        foreign.forEach { f ->
            Row(Modifier.fillMaxWidth().bottomRule(Sg.soft, 1.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Txt(if (f.locked) "Private" else f.title.ifBlank { "Untitled" }, weight = FontWeight.Medium, maxLines = 1)
                    Txt("${f.label} · in ${f.code}", size = 11.sp, color = Sg.mute, maxLines = 1)
                }
                SqButton("Open", { state.openPage(f.pageId); onDismiss() }, minHeight = 32.dp, size = 11.sp)
                SqButton("Unlink", { state.unlinkPages(page.id, f.pageId) }, minHeight = 32.dp, size = 11.sp)
            }
        }
        if (linked.isEmpty() && foreign.isEmpty()) Txt("No links yet. Linked pages show as lines on the map; pages in other notebooks show as grey tiles.", size = 12.sp, color = Sg.mute)
        linked.forEach { p ->
            Row(Modifier.fillMaxWidth().bottomRule(Sg.soft, 1.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Txt(p.title.ifBlank { "Untitled" }, weight = FontWeight.Medium, maxLines = 1)
                    Txt("${data.ids[p.id] ?: ""} · ${data.notebook(p.notebookId)?.name ?: "Loose page"}", size = 11.sp, color = Sg.mute, maxLines = 1)
                }
                SqButton("Open", { state.openPage(p.id); onDismiss() }, minHeight = 32.dp, size = 11.sp)
                SqButton("Unlink", { state.unlinkPages(page.id, p.id) }, minHeight = 32.dp, size = 11.sp)
            }
        }
        if (adding) {
            Field(query, { query = it.take(60) }, Modifier.fillMaxWidth(), placeholder = "Find a page to link", size = 13.sp)
            val q = query.trim().lowercase()
            val linkedIds = linked.map { it.id }.toSet()
            val options = data.pages.filter { it.id != page.id && it.id !in linkedIds }
                .filter { q.isEmpty() || it.title.lowercase().contains(q) || (data.ids[it.id] ?: "").lowercase().contains(q) }
                .sortedByDescending { it.updatedAt }.take(30)
            Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).border(1.dp, Sg.soft).verticalScroll(rememberScrollState())) {
                options.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { state.linkPages(page.id, p.id); query = "" }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Txt(data.ids[p.id] ?: "", Modifier.width(130.dp), size = 11.sp, color = Sg.mute, maxLines = 1)
                        Txt(p.title.ifBlank { "Untitled" }, maxLines = 1, size = 13.sp)
                    }
                }
                if (options.isEmpty()) Txt("No other pages match.", Modifier.padding(10.dp), size = 12.sp, color = Sg.mute)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!adding) SqButton("Link a page…", { adding = true })
            SqButton("Link to a new page", { state.newLinkedPage(page.id); onDismiss() })
            Spacer(Modifier.weight(1f))
            SqButton("Done", onDismiss, selected = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageDialog(state: AppState, data: LibraryData, page: PageEntity, onDismiss: () -> Unit) {
    var tags by remember { mutableStateOf(tagsOf(page.tags).joinToString(", ")) }
    SgDialog("Page", onDismiss) {
        Row(Modifier.fillMaxWidth().border(Sg.border, Sg.ink).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Notebook", weight = FontWeight.Medium)
                Txt("Moving a page changes its ID to the new notebook's code.", size = 12.sp, color = Sg.mute)
            }
            NotebookPicker(page.notebookId, data.notebooks, { id -> state.movePageTo(page.id, id, null) })
        }
        val nbPrivate = data.notebook(page.notebookId)?.isPrivate == true
        ToggleRow(
            "Private",
            when {
                nbPrivate -> "The notebook is private, so this page is too."
                !Crypto.available -> "Needs the master password to open. On this device private pages are hidden, not yet encrypted."
                else -> "Needs the master password to open. Ink and text are encrypted on this device."
            },
            page.isPrivate || nbPrivate,
            { on -> if (!nbPrivate) state.setPagePrivate(page.id, on) },
            Modifier.fillMaxWidth(),
        )
        val groups = state.groups.collectAsState().value.filter { it.notebookId == page.notebookId }
        if (page.notebookId != null) {
            // Label on top, group buttons wrapping underneath, so neither squeezes the other.
            Column(Modifier.fillMaxWidth().border(Sg.border, Sg.ink).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("Group", weight = FontWeight.Medium)
                Txt(if (groups.isEmpty()) "This notebook has no groups yet. Make one on the map." else "Groups gather pages inside the notebook view.", size = 12.sp, color = Sg.mute)
                if (groups.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SqButton("None", { state.setPageGroup(page.id, null) }, selected = page.groupId == null, minHeight = 34.dp, size = 11.sp)
                        groups.forEach { g ->
                            SqButton(g.name, { state.setPageGroup(page.id, g.id) }, selected = page.groupId == g.id, minHeight = 34.dp, size = 11.sp)
                        }
                    }
                }
            }
        }
        Txt("Paper", size = 12.sp, color = Sg.mute)
        var paperDlg by remember { mutableStateOf(false) }
        val spec = app.signotes.model.PaperSpec.parse(page.paper)
        SqButton("${spec.kind.label}  ▾", { paperDlg = true }, size = 12.sp)
        if (paperDlg) PaperDialog(spec, { pp -> state.patchPage(page.id) { it.copy(paper = pp.encode()) } }) { paperDlg = false }
        Txt("Tags", size = 12.sp, color = Sg.mute)
        Field(tags, { tags = it.take(200) }, Modifier.fillMaxWidth(), placeholder = "e.g. urgent, client")
        Txt("Created ${dotDateTime(page.createdAt)} · edited ${dotDateTime(page.updatedAt)}", size = 12.sp, color = Sg.mute)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SqButton("Done", {
                val list = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(20)
                state.patchPage(page.id) { it.copy(tags = tagsJson(list)) }
                onDismiss()
            }, selected = true)
        }
    }
}

@Composable
private fun DateDialog(page: PageEntity, onSet: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(dotDateTime(page.pageDate)) }
    val parsed = parseDotDateTime(text)
    SgDialog("Page date", onDismiss, width = 380.dp) {
        Txt("The date header for this page. It sets the YYMMDD part of the page ID.", size = 12.sp, color = Sg.mute)
        Field(text, { text = it.take(16) }, Modifier.widthIn(max = 240.dp).fillMaxWidth(), placeholder = "dd.mm.yy hh:mm")
        if (parsed == null) Txt("Use dd.mm.yy hh:mm, e.g. 05.12.26 09:30", size = 12.sp, color = Sg.err)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            SqButton("Cancel", onDismiss)
            SqButton("Save", { parsed?.let { onSet(it); onDismiss() } }, accent = true, enabled = parsed != null)
        }
    }
}

private val tagSerializer = ListSerializer(String.serializer())

fun tagsOf(json: String): List<String> = try {
    Json.decodeFromString(tagSerializer, json)
} catch (_: Exception) {
    emptyList()
}

fun tagsJson(list: List<String>): String = Json.encodeToString(tagSerializer, list)

/**
 * Phone tool sheet that slides up from the bottom. A separate function so AnimatedVisibility isn't
 * resolved against the surrounding Column's scope (which Compose's DSL rules forbid there).
 */
@Composable
private fun SlideUpSheet(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(tween(220)) { it } + fadeIn(tween(180)),
        exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(160)),
    ) { content() }
}

/** Zoom out / level (click for page width) / zoom in, beside undo and redo. Pinch and Ctrl + wheel also zoom. */
@Composable
private fun ZoomControls(editor: app.signotes.state.PageEditor, h: Dp = 46.dp, narrow: Boolean = false) {
    fun zoomTo(z: Float) { editor.zoomCmd = z.coerceIn(app.signotes.state.MIN_ZOOM, app.signotes.state.MAX_ZOOM) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        SqButton("−", { zoomTo(editor.zoom / 1.25f) }, minHeight = h, enabled = editor.zoom > app.signotes.state.MIN_ZOOM + 0.001f)
        SqButton("${(editor.zoom * 100).roundToInt()}%", { zoomTo(1f) }, Modifier.width(if (narrow) 62.dp else 76.dp), minHeight = h, size = 12.sp)
        SqButton("+", { zoomTo(editor.zoom * 1.25f) }, minHeight = h, enabled = editor.zoom < app.signotes.state.MAX_ZOOM - 0.001f)
    }
}

/** Ctrl + these format text in the page view: B bold, I italic, U underline, Shift+X strikethrough, ] / [ size. */
private val FORMAT_KEYS = setOf(Key.B, Key.I, Key.U, Key.X, Key.RightBracket, Key.LeftBracket, Key.Period, Key.Comma)

/**
 * The page ID, tap to copy: the copy carries the constellation code (WORK·CW-2612050003), as every
 * ID that leaves the app does. [content] gets true for a moment after copying.
 */
@Suppress("DEPRECATION")
@Composable
private fun CopyId(state: AppState, id: String, size: androidx.compose.ui.unit.TextUnit, content: @Composable (Boolean) -> Unit) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1400); copied = false } }
    Box(Modifier.clickable(enabled = id.isNotBlank()) {
        clip.setText(androidx.compose.ui.text.AnnotatedString(app.signotes.export.prefixed(state.active.code, id)))
        copied = true
    }) { content(copied) }
}
