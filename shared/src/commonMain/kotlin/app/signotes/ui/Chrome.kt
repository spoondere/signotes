package app.signotes.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import app.signotes.data.FolderEntity
import app.signotes.data.NOTEBOOK_COLOURS
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.data.View
import app.signotes.model.LOOSE_CODE
import app.signotes.model.Paper
import app.signotes.model.normaliseCode
import app.signotes.model.suggestCode
import app.signotes.platform.Crypto
import app.signotes.platform.Platform
import app.signotes.state.AppState
import app.signotes.state.SaveState

fun Modifier.bottomRule(color: Color = Sg.ink, width: Dp = 1.5.dp): Modifier = drawBehind {
    val w = width.toPx()
    drawLine(color, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
}

// ---------- dialogs ----------

@Composable
fun SgDialog(title: String, onDismiss: () -> Unit, width: Dp = 480.dp, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        app.signotes.platform.PenBlock()
        Box(Modifier.padding(end = 6.dp, bottom = 6.dp)) {
            Column(
                Modifier
                    .widthIn(max = width)
                    .fillMaxWidth()
                    .hardShadow()
                    .background(Sg.bg)
                    .border(Sg.border, Sg.ink)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Txt(title, size = 20.sp, weight = FontWeight.Bold)
                content()
            }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    SgDialog(title, onDismiss, width = 420.dp) {
        Txt(message, color = Sg.mute)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            SqButton("Cancel", onDismiss)
            SqButton(confirm, { onConfirm(); onDismiss() }, accent = true)
        }
    }
}

/** Create or edit a notebook: name, ID, subheading, description, colour. */
@Composable
fun NotebookDialog(
    existing: NotebookEntity?,
    notebooks: List<NotebookEntity>,
    folders: List<FolderEntity>,
    onSave: (name: String, code: String, sub: String, desc: String, colour: String, folderId: String?, newFolder: String?, priv: Boolean) -> Unit,
    onDelete: (NotebookEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var folderId by remember { mutableStateOf(existing?.folderId?.takeIf { id -> folders.any { it.id == id } }) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var folderMenu by remember { mutableStateOf(false) }
    val taken = notebooks.filter { it.id != existing?.id }.map { it.code }.toSet()
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var code by remember { mutableStateOf(existing?.code ?: suggestCode("Notebook", taken)) }
    var codeTouched by remember { mutableStateOf(existing != null) }
    var sub by remember { mutableStateOf(existing?.subheading ?: "") }
    var desc by remember { mutableStateOf(existing?.description ?: "") }
    var colour by remember {
        mutableStateOf(existing?.colour ?: NOTEBOOK_COLOURS.firstOrNull { c -> notebooks.none { it.colour.equals(c, true) } } ?: NOTEBOOK_COLOURS[0])
    }
    var hex by remember { mutableStateOf(colour) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var priv by remember { mutableStateOf(existing?.isPrivate ?: false) }
    var pickColour by remember { mutableStateOf(false) }
    if (pickColour) ColourPickerDialog(parseHex(colour) ?: Sg.mute, { c -> colour = c; hex = c }, { pickColour = false })

    fun save() {
        val c = normaliseCode(code)
        error = when {
            c.length != 2 -> "The notebook ID needs exactly two letters or digits."
            c == LOOSE_CODE -> "XX is kept for loose pages. Pick another ID."
            c in taken -> "“$c” is already used by ${notebooks.first { it.code == c }.name}."
            else -> null
        }
        if (error == null) {
            onSave(name.trim().ifBlank { "Untitled notebook" }, c, sub.trim(), desc.trim(), colour, folderId, newFolder?.trim()?.ifBlank { "New folder" }, priv)
            onDismiss()
        }
    }
    // A new notebook with a name is made, not lost, when you tap outside the dialog (Cancel still cancels).
    val outside = { if (existing == null && name.isNotBlank()) save() else onDismiss() }

    SgDialog(if (existing == null) "New notebook" else "Edit notebook", outside) {
        Field(name, {
            name = it
            if (!codeTouched) code = suggestCode(it.ifBlank { "Notebook" }, taken)
        }, Modifier.fillMaxWidth(), placeholder = "Name")
        Row(Modifier.fillMaxWidth().border(Sg.border, Sg.ink).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Notebook ID", weight = FontWeight.Medium)
                Txt("Two letters or digits. Page IDs start with it, e.g. AA-2612050001. XX is kept for loose pages.", size = 12.sp, color = Sg.mute)
            }
            Field(code, { code = normaliseCode(it); codeTouched = true }, Modifier.width(76.dp), size = 20.sp, weight = FontWeight.Bold)
        }
        Field(sub, { sub = it.take(40) }, Modifier.fillMaxWidth(), placeholder = "Subheading (optional)")
        Field(desc, { desc = it.take(60) }, Modifier.fillMaxWidth(), placeholder = "Description (optional)")
        Row(Modifier.fillMaxWidth().border(Sg.border, Sg.ink).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Folder", weight = FontWeight.Medium)
                Txt("Notebooks in the same folder sit together on the map.", size = 12.sp, color = Sg.mute)
            }
            Box {
                val label = when {
                    newFolder != null -> "New folder  ▾"
                    folderId != null -> (folders.firstOrNull { it.id == folderId }?.name ?: "Folder") + "  ▾"
                    else -> "No folder  ▾"
                }
                SqButton(label, { folderMenu = !folderMenu })
                if (folderMenu) {
                    Popup(offset = IntOffset(0, 48), onDismissRequest = { folderMenu = false }) {
                        app.signotes.platform.PenBlock()
                        Column(
                            Modifier.widthIn(min = 200.dp, max = 300.dp).heightIn(max = 320.dp).hardShadow(5.dp)
                                .background(Sg.bg).border(Sg.border, Sg.ink).verticalScroll(rememberScrollState()),
                        ) {
                            PickRow("No folder", Sg.bg, folderId == null && newFolder == null) { folderId = null; newFolder = null; folderMenu = false }
                            folders.forEach { f ->
                                PickRow(f.name, Sg.ink, f.id == folderId && newFolder == null) { folderId = f.id; newFolder = null; folderMenu = false }
                            }
                            PickRow("+ New folder…", Sg.acc, newFolder != null) { newFolder = ""; folderMenu = false }
                        }
                    }
                }
            }
        }
        newFolder?.let { nf -> Field(nf, { newFolder = it.take(40) }, Modifier.fillMaxWidth(), placeholder = "New folder name") }
        Row(Modifier.fillMaxWidth().border(Sg.border, Sg.ink).padding(12.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Txt("Colour", weight = FontWeight.Medium)
                Txt("Used for the tile, spine and page markers.", size = 12.sp, color = Sg.mute)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NOTEBOOK_COLOURS.take(4).forEach { c -> Swatch(c, colour.equals(c, true)) { colour = c; hex = c } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Three more presets, then the colour selector in the last place.
                    NOTEBOOK_COLOURS.drop(4).take(3).forEach { c -> Swatch(c, colour.equals(c, true)) { colour = c; hex = c } }
                    val custom = NOTEBOOK_COLOURS.take(7).none { it.equals(colour, true) }
                    ColourPickerTile(if (custom) parseHex(colour) else null, custom) { pickColour = true }
                }
            }
        }
        ToggleRow(
            "Private notebook",
            if (Crypto.available) "Every page in it needs the master password to open, and is encrypted on this device."
            else "Every page in it needs the master password to open. On this device they are hidden, not yet encrypted.",
            priv, { priv = it }, Modifier.fillMaxWidth(),
        )
        error?.let { Txt(it, color = Sg.err, size = 13.sp) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (existing != null) SqButton("Delete notebook", { confirmDelete = true })
            Spacer(Modifier.weight(1f))
            SqButton("Cancel", onDismiss)
            SqButton(if (existing == null) "Create" else "Save", { save() }, accent = true)
        }
    }
    if (confirmDelete && existing != null) {
        ConfirmDialog(
            "Delete ${existing.name}?",
            "Its pages stay in Signotes as loose pages (XX).",
            "Delete",
            onConfirm = { onDelete(existing); onDismiss() },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
fun Swatch(hex: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(28.dp)
            .then(if (selected) Modifier.border(2.dp, Sg.ink).padding(3.dp) else Modifier)
            .background(parseHex(hex) ?: Sg.mute)
            .border(Sg.border, Sg.ink)
            .clickable(onClick = onClick),
    )
}

/** A button that opens a list of notebooks (plus "Loose page"). */
@Composable
fun NotebookPicker(
    selectedId: String?,
    notebooks: List<NotebookEntity>,
    onPick: (String?) -> Unit,
    modifier: Modifier = Modifier,
    looseLabel: String = "XX · Loose page",
) {
    var expanded by remember { mutableStateOf(false) }
    val current = notebooks.firstOrNull { it.id == selectedId }
    Box(modifier) {
        val label = if (current != null) "${current.code} · ${current.name}  ▾" else "$looseLabel  ▾"
        SqButton(label, { expanded = !expanded })
        if (expanded) {
            Popup(offset = IntOffset(0, 48), onDismissRequest = { expanded = false }) {
                app.signotes.platform.PenBlock()
                Column(
                    Modifier
                        .widthIn(min = 220.dp, max = 320.dp)
                        .heightIn(max = 360.dp)
                        .hardShadow(5.dp)
                        .background(Sg.bg)
                        .border(Sg.border, Sg.ink)
                        .verticalScroll(rememberScrollState()),
                ) {
                    PickRow(looseLabel, Sg.ink, selectedId == null) { onPick(null); expanded = false }
                    notebooks.forEach { nb ->
                        PickRow("${nb.code} · ${nb.name}", parseHex(nb.colour) ?: Sg.mute, nb.id == selectedId) { onPick(nb.id); expanded = false }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(label: String, colour: Color, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (selected) Sg.soft else Sg.bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).background(colour).border(1.dp, Sg.ink))
        Txt(label, Modifier.padding(start = 10.dp), maxLines = 1, weight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
fun SettingsDialog(state: AppState, onDismiss: () -> Unit) {
    val p = state.prefs
    var shortcuts by remember { mutableStateOf(false) }
    if (shortcuts) { ShortcutsDialog { shortcuts = false }; return }
    SgDialog("Settings", onDismiss) {
        SettingsSection("Pen and input", "Stylus, palm rejection, pressure, low-latency ink, shortcuts") {
            ToggleRow("Stylus only", "Fingers scroll and only the pen draws, so a resting palm leaves no marks.", p.stylusOnly, { v ->
                state.updatePrefs { it.copy(stylusOnly = v) }
            }, Modifier.fillMaxWidth())
            if (!p.stylusOnly) ToggleRow("Palm rejection", "While you use the pen (touching or hovering), a finger or palm on the screen doesn't draw. Fingers draw again a moment after the pen leaves.", p.palmRejection, { v ->
                state.updatePrefs { it.copy(palmRejection = v) }
            }, Modifier.fillMaxWidth())
            ToggleRow("Pressure sensitivity", "Pen and pencil width follow stylus pressure.", p.pressure, { v ->
                state.updatePrefs { it.copy(pressure = v) }
            }, Modifier.fillMaxWidth())
            if (app.signotes.platform.FrontInk.supported) ToggleRow(
                "Low-latency ink",
                "Pen and marker strokes appear on screen sooner, drawn straight to the display while you write. Turn off if ink flickers or shows in the wrong place.",
                p.lowLatencyInk, { v -> state.updatePrefs { it.copy(lowLatencyInk = v) } }, Modifier.fillMaxWidth(),
            )
            if (app.signotes.platform.PenLayer.supported) ToggleRow(
                "Boox pen",
                "On Boox tablets the e-ink display itself draws pen, pencil and marker strokes as you write, which is much faster. " +
                    "The app's own drawing replaces it when you lift the pen. Turn off if strokes land in the wrong place.",
                p.booxPen, { v -> state.updatePrefs { it.copy(booxPen = v) } }, Modifier.fillMaxWidth(),
            )
            if (app.signotes.platform.PenLayer.supported && p.booxPen) {
                // What the Boox pen layer is doing (refreshes while Settings is open).
                var tick by remember { mutableStateOf(0) }
                LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); tick++ } }
                val status = remember(tick) { app.signotes.platform.PenLayer.status }
                Txt(status, Modifier.fillMaxWidth().background(Sg.soft).padding(8.dp), size = 11.sp, color = Sg.sub)
            }
            if (app.signotes.platform.PenPredictor.supported) ToggleRow(
                "Pen prediction",
                "Draws a short guess of where the pen is heading, so the line keeps up with the nib. Turn off on e-ink or other slow screens, where the guess can show as a stray tail.",
                p.penPrediction, { v -> state.updatePrefs { it.copy(penPrediction = v) } }, Modifier.fillMaxWidth(),
            )
            SqButton("Keyboard shortcuts…", { shortcuts = true }, size = 12.sp)
        }
        SettingsSection("Display", "E-ink, light or dark, map drift" + if (Platform.name == "Desktop") ", full screen" else "") {
            ToggleRow(
                "E-ink display",
                "For e-paper screens such as Boox: darker greys, black outlines on page tiles, a plain white map, and no animations between views. " +
                    "Turning it on also stops Map drift and pen prediction; you can turn those back on.",
                p.eInk, { v ->
                    state.updatePrefs { if (v) it.copy(eInk = true, mapDrift = false, penPrediction = false) else it.copy(eInk = false) }
                }, Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SqButton("Light", { state.updatePrefs { it.copy(darkMode = false) } }, selected = !p.darkMode, size = 12.sp)
                SqButton("Dark", { state.updatePrefs { it.copy(darkMode = true) } }, selected = p.darkMode, size = 12.sp)
            }
            Txt("Dark mode changes the app around your pages; the pages themselves stay white so ink colours look the same.", size = 12.sp, color = Sg.mute)
            ToggleRow("Map drift", "Tiles on the map float gently in place. Off: they stay still once arranged.", p.mapDrift, { v ->
                state.updatePrefs { it.copy(mapDrift = v) }
            }, Modifier.fillMaxWidth())
            if (Platform.name == "Desktop") ToggleRow(
                "Full screen",
                "Borderless, over the whole screen and the taskbar. F11 turns it on and off.",
                state.fullscreen, { v -> state.fullscreen = v }, Modifier.fillMaxWidth(),
            )
        }
        SettingsSection("Pages and handwriting", "Paper for new pages, handwriting recognition") {
            Txt("Paper for new pages", size = 12.sp, color = Sg.mute)
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Paper.entries.forEach { pp ->
                    SqButton(pp.label, { state.updatePrefs { it.copy(defaultPaper = pp.name.lowercase()) } }, selected = Paper.of(p.defaultPaper) == pp, size = 12.sp)
                }
            }
            HandwritingSettings(state)
        }
        SettingsSection("Private pages", if (state.hasPassword) "Master password set" else "Master password, locking") {
            PrivateSettings(state)
        }
        SettingsSection("Sync and backup", "OneDrive sync, export and import") {
            SyncSettings(state)
            BackupSettings(state)
        }
        if (state.updates.supported) SettingsSection("Updates", state.updates.latest?.let { "Version ${it.version} is available" } ?: "Check GitHub for a newer version", highlight = state.updates.latest != null) {
            UpdateSettings(state)
        }
        SettingsSection("About and storage", "${app.signotes.AppInfo.NAME} ${app.signotes.AppInfo.VERSION} · ${Platform.name}") {
            Txt("Saved on this device, automatically.\n${Platform.dataDir()}", size = 12.sp, color = Sg.mute)
            Txt("${app.signotes.AppInfo.NAME} ${app.signotes.AppInfo.VERSION} · ${Platform.name}\nBy ${app.signotes.AppInfo.AUTHOR} · ${app.signotes.AppInfo.LICENSE}", size = 12.sp, color = Sg.mute)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SqButton("Done", onDismiss, selected = true) }
    }
}

/** Sections open in Settings, kept while the app runs so Settings reopens as it was left. */
private val openSettings = androidx.compose.runtime.mutableStateListOf<String>()

/** A Settings category: a bar with its name and what's inside; tap to open or close it. */
@Composable
private fun SettingsSection(title: String, summary: String, highlight: Boolean = false, content: @Composable () -> Unit) {
    val open = title in openSettings
    Column(Modifier.fillMaxWidth().border(Sg.border, if (highlight) Sg.acc else Sg.ink)) {
        Row(
            Modifier.fillMaxWidth().background(if (open) Sg.soft else Sg.bg)
                .clickable { if (open) openSettings.remove(title) else openSettings.add(title) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Txt(title, size = 14.sp, weight = FontWeight.Bold, color = if (highlight) Sg.acc else Sg.ink)
                if (!open) Txt(summary, size = 11.sp, color = Sg.mute, maxLines = 1)
            }
            Txt(if (open) "−" else "+", size = 18.sp, weight = FontWeight.Bold)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** Settings → Keyboard shortcuts: every shortcut, by section (from [SHORTCUTS]). */
@Composable
fun ShortcutsDialog(onDismiss: () -> Unit) {
    SgDialog("Keyboard shortcuts", onDismiss, width = 560.dp) {
        SHORTCUTS.forEach { (section, rows) ->
            Txt(section, weight = FontWeight.Bold, size = 13.sp, color = Sg.mute)
            Column(Modifier.fillMaxWidth().border(1.dp, Sg.dot)) {
                rows.forEachIndexed { i, (keys, what) ->
                    Row(
                        Modifier.fillMaxWidth().then(if (i > 0) Modifier.background(Sg.soft.copy(alpha = if (i % 2 == 1) 1f else 0f)) else Modifier).padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(keys, Modifier.width(210.dp), size = 12.sp, weight = FontWeight.Bold, color = Sg.acc)
                        Txt(what, Modifier.weight(1f), size = 12.sp)
                    }
                }
            }
        }
        Txt("Letter keys work when no text box has the cursor. Cmd works in place of Ctrl on macOS.", size = 11.sp, color = Sg.mute)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SqButton("Done", onDismiss, selected = true) }
    }
}

// ---------- top bar and tabs ----------

/** One entry of a [MenuButton]: its label and what it does. */
typealias MenuItem = Pair<String, () -> Unit>

/** A button that opens a list of actions (phone layout puts most buttons in one of these). */
@Composable
fun MenuButton(label: String, items: List<MenuItem>, height: Dp = 34.dp, accent: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    val dy = with(LocalDensity.current) { height.roundToPx() + 6.dp.roundToPx() }
    Box {
        SqButton(label, { expanded = !expanded }, minHeight = height, size = 11.sp, accent = accent)
        if (expanded) {
            Popup(offset = IntOffset(0, dy), onDismissRequest = { expanded = false }) {
                app.signotes.platform.PenBlock()
                Column(Modifier.widthIn(min = 200.dp, max = 300.dp).heightIn(max = 480.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink).verticalScroll(rememberScrollState())) {
                    items.forEach { (text, act) ->
                        Txt(text, Modifier.fillMaxWidth().clickable { expanded = false; act() }.padding(horizontal = 14.dp, vertical = 13.dp), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Open tabs as a menu (phone layout): switch, close one, or close all. */
@Composable
fun TabsMenu(state: AppState, pages: Map<String, PageEntity>, activeId: String?, height: Dp = 34.dp) {
    var expanded by remember { mutableStateOf(false) }
    val tabs = state.prefs.tabs
    if (tabs.isEmpty()) return
    val dy = with(LocalDensity.current) { height.roundToPx() + 6.dp.roundToPx() }
    Box {
        SqButton("Tabs ${tabs.size} ▾", { expanded = !expanded }, minHeight = height, size = 11.sp)
        if (expanded) {
            Popup(offset = IntOffset(0, dy), onDismissRequest = { expanded = false }) {
                app.signotes.platform.PenBlock()
                Column(Modifier.widthIn(min = 220.dp, max = 320.dp).heightIn(max = 480.dp).hardShadow(4.dp).background(Sg.bg).border(Sg.border, Sg.ink).verticalScroll(rememberScrollState())) {
                    tabs.forEach { id ->
                        val pg = pages[id]
                        Row(
                            Modifier.fillMaxWidth().background(if (id == activeId) Sg.ink else Sg.bg).clickable { expanded = false; state.openPage(id) }.padding(start = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val fg = if (id == activeId) Sg.bg else Sg.ink
                            if (pg != null && state.isPrivate(pg)) Box(Modifier.padding(end = 6.dp)) { IcoLock(fg, state.isLocked(pg), 12.dp) }
                            Txt(state.tabLabel(id, pg).ifBlank { "Untitled" }, Modifier.weight(1f), color = fg, size = 13.sp, maxLines = 1)
                            Box(Modifier.size(44.dp).clickable { state.closeTab(id) }, contentAlignment = Alignment.Center) { Txt("×", color = fg, size = 16.sp) }
                        }
                    }
                    Txt("Close all tabs", Modifier.fillMaxWidth().clickable { expanded = false; state.closeAllTabs() }.padding(14.dp), size = 13.sp, color = Sg.mute)
                }
            }
        }
    }
}

/** "Lock" while private pages are unlocked; "Unlock" otherwise. */
@Composable
fun LockButton(state: AppState, height: Dp, size: androidx.compose.ui.unit.TextUnit = 14.sp) {
    if (state.unlocked) SqButton("Lock", { state.lock() }, minHeight = height, size = size)
    else SqButton("Unlock", { state.withUnlock { } }, minHeight = height, size = size)
}

/** The save square: green when saved, outlined while saving, red on error. */
@Composable
fun SaveBadgeSquare(state: SaveState) {
    val m = Modifier.size(11.dp)
    when (state) {
        SaveState.Saved -> Box(m.background(Sg.ok))
        SaveState.Saving -> Box(m.background(Sg.bg).border(1.5.dp, Sg.ink))
        SaveState.Error -> Box(m.background(Sg.err))
    }
}

@Composable
fun SaveBadge(state: SaveState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SaveBadgeSquare(state)
        Txt(
            when (state) { SaveState.Saved -> "Saved"; SaveState.Saving -> "Saving…"; SaveState.Error -> "Save error, retrying" },
            Modifier.padding(start = 6.dp), size = 12.sp, color = if (state == SaveState.Error) Sg.err else Sg.mute,
        )
    }
}

@Composable
fun PageTab(title: String, active: Boolean, onClick: () -> Unit, onClose: () -> Unit, height: Dp = 40.dp, lock: Boolean? = null, dim: Boolean = false) {
    Row(
        Modifier
            .height(height)
            .background(if (active) Sg.ink else Sg.bg)
            .border(Sg.border, Sg.ink)
            .clickable(onClick = onClick)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lock != null) Box(Modifier.padding(end = 6.dp)) { IcoLock(if (active) Sg.bg else Sg.ink, lock, 13.dp) }
        // dim: a page of another constellation (opening it switches, or asks to load it).
        Txt(title.ifBlank { "Untitled" }, Modifier.widthIn(max = 180.dp), size = 13.sp, color = if (active) Sg.bg else if (dim) Sg.mute else Sg.ink, maxLines = 1)
        Box(Modifier.fillMaxHeight().width(36.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Txt("×", size = 16.sp, color = if (active) Sg.bg else Sg.ink)
        }
    }
}

/** Top bar for Map (library) and Open views: brand, view switch, open tabs, close all, settings. */
@Composable
fun TopBar(state: AppState, pages: Map<String, PageEntity>) {
    val p = state.prefs
    if (LocalCompact.current) {
        // Phone: logo, the view switch, tabs and everything else in menus.
        Row(
            Modifier.fillMaxWidth().height(52.dp).bottomRule().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.clickable { state.goHome() }.padding(4.dp)) { LogoMark(20.dp) }
            Row {
                SqButton("Map", { state.go(View.Library) }, selected = state.view == View.Library, minHeight = 34.dp, size = 11.sp)
                SqButton("Open", { state.go(View.Open) }, selected = state.view == View.Open, minHeight = 34.dp, size = 11.sp)
            }
            Spacer(Modifier.weight(1f))
            SyncBadge(state, compact = true, dotOnly = true)
            TabsMenu(state, pages, null)
            val more = buildList<MenuItem> {
                if (state.hasPassword) add((if (state.unlocked) "Lock private pages" else "Unlock private pages") to { if (state.unlocked) state.lock() else state.withUnlock { } })
                add("Settings" to { state.settingsOpen = true })
            }
            MenuButton("More ▾", more)
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().height(60.dp).bottomRule().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.clickable { state.goHome() }.padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogoMark(22.dp)
            Txt("Signotes", Modifier.padding(start = 8.dp), weight = FontWeight.Bold)
        }
        Row {
            SqButton("Map", { state.go(View.Library) }, selected = state.view == View.Library, minHeight = 38.dp)
            SqButton("Open", { state.go(View.Open) }, selected = state.view == View.Open, minHeight = 38.dp)
        }
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            p.tabs.forEach { id ->
                val pg = pages[id]
                PageTab(state.tabLabel(id, pg), false, { state.openPage(id) }, { state.closeTab(id) }, 38.dp,
                    lock = pg?.takeIf { state.isPrivate(it) }?.let { state.isLocked(it) }, dim = state.tabElsewhere(id))
            }
        }
        if (state.hasPassword) LockButton(state, 38.dp)
        SyncBadge(state)
        if (p.tabs.isNotEmpty()) SqButton("Close all tabs", { state.closeAllTabs() }, minHeight = 38.dp)
        SqButton("Settings", { state.settingsOpen = true }, minHeight = 38.dp)
    }
}
