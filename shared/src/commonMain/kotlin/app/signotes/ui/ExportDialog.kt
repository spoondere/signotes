package app.signotes.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.export.ExportFormat
import app.signotes.export.ExportItem
import app.signotes.export.decode
import app.signotes.platform.Platform
import app.signotes.platform.fileDialogsAvailable
import app.signotes.platform.rememberFileOpener
import app.signotes.export.Protect
import app.signotes.platform.rememberFileSaver
import app.signotes.state.AppState
import app.signotes.state.ExportTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Scope(val label: String) { Page("One page"), Notebook("One notebook"), All("This constellation"), Everything("Every constellation") }

/** File name in the house style: YYMMDD Signotes <what>.<ext>, with only safe characters. */
fun exportName(what: String, ext: String): String {
    val f = Platform.localFields(Platform.nowMillis())
    val ymd = "${(f[0] % 100).toString().padStart(2, '0')}${f[1].toString().padStart(2, '0')}${f[2].toString().padStart(2, '0')}"
    val safe = what.map { c -> if (c.isLetterOrDigit() || c == ' ' || c == '.' || c == '_' || c == '-') c else ' ' }
        .joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ").take(100)
    return "$ymd Signotes $safe".trim() + "." + ext
}

/** Export a page, a notebook or everything as PDF, PNG, Markdown or a Signotes file. */
@Composable
fun ExportDialog(state: AppState, data: LibraryData, target: ExportTarget) {
    val scope = rememberCoroutineScope()
    val tm = rememberTextMeasurer(cacheSize = 32)
    val faces = LocalTypefaces.current
    val density = LocalDensity.current

    var sc by remember {
        mutableStateOf(when (target) { is ExportTarget.Page -> Scope.Page; is ExportTarget.Notebook -> Scope.Notebook; ExportTarget.All -> Scope.All })
    }
    var pageId by remember { mutableStateOf((target as? ExportTarget.Page)?.id ?: data.pages.maxByOrNull { it.updatedAt }?.id) }
    var nbId by remember {
        mutableStateOf(
            (target as? ExportTarget.Notebook)?.id
                ?: (target as? ExportTarget.Page)?.let { t -> data.pageById[t.id]?.notebookId }
                ?: data.notebooks.firstOrNull()?.id,
        )
    }
    var format by remember { mutableStateOf(ExportFormat.Pdf) }
    var paper by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pagePicker by remember { mutableStateOf(false) }
    // Password protection for Signotes files (required when private pages go in).
    var protectOn by remember { mutableStateOf(false) }
    var pw1 by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }

    if (sc != Scope.Page && format == ExportFormat.Png) format = ExportFormat.Pdf
    // Every constellation goes in one Signotes file (a folder each); the other formats are per constellation.
    if (sc == Scope.Everything) format = ExportFormat.Signotes

    val pages: List<PageEntity> = when (sc) {
        Scope.Page -> listOfNotNull(pageId?.let { data.pageById[it] })
        Scope.Notebook -> data.pages.filter { it.notebookId == nbId }
        Scope.All, Scope.Everything -> data.pages
    }
    val locked = pages.count { state.isLocked(it) }
    val privateIn = pages.any { state.isPrivate(it) && !state.isLocked(it) } ||
        (sc == Scope.Everything && state.constellations.any { !it.deleted && it.isPrivate })
    val mustProtect = format == ExportFormat.Signotes && privateIn && Protect.available
    val protecting = format == ExportFormat.Signotes && Protect.available && (protectOn || mustProtect)
    val pwOk = !protecting || (pw1.length >= Protect.MIN_LENGTH && pw1 == pw2)
    suspend fun sealed(bytes: ByteArray): ByteArray =
        if (protecting) withContext(Dispatchers.Default) { Protect.protect(bytes, pw1) } else bytes
    val nb: NotebookEntity? = data.notebook(nbId)

    val save = rememberFileSaver { ok ->
        busy = false
        message = if (ok) "Saved." else "Not saved."
    }

    fun run() {
        if (busy || (pages.isEmpty() && sc != Scope.Everything)) return
        busy = true
        message = "Preparing…"
        scope.launch {
            try {
                state.flushAll()
                // Whole constellations as Signotes files: a folder per constellation, ready to import as such.
                if (format == ExportFormat.Signotes && (sc == Scope.All || sc == Scope.Everything)) {
                    val ids = if (sc == Scope.All) listOf(state.activeId) else state.constellations.filter { !it.deleted }.map { it.id }
                    val (raw, n, anyPrivate) = state.constellationArchive(ids)
                    if (anyPrivate && !protecting && Protect.available) {
                        busy = false
                        protectOn = true
                        message = "Some of these pages are private: set a password for the file, then export again."
                        return@launch
                    }
                    if (protecting) message = "Encrypting the file…"
                    val bytes = sealed(raw)
                    val what = if (sc == Scope.All) "${state.active.code} ${state.active.name}" else "Every constellation"
                    message = "$n page${if (n == 1) "" else "s"}. Choose where to save…"
                    withContext(Dispatchers.Main) { save(exportName(what, "signotes"), format.mime, bytes) }
                    return@launch
                }
                val items: List<ExportItem> = state.exporter.load(pages, data.ids, data.notebooks)
                if (items.isEmpty()) { busy = false; message = "Nothing to export: the pages are locked."; return@launch }
                val what = when (sc) {
                    Scope.Page -> items[0].let { "${it.pid} ${it.page.title}" }
                    Scope.Notebook -> nb?.let { "${it.code} ${it.name}" } ?: "Loose pages"
                    Scope.All, Scope.Everything -> "${state.active.code} ${state.active.name}"
                }
                val title = when (sc) {
                    Scope.Page -> items[0].page.title.ifBlank { "Untitled" }
                    Scope.Notebook -> nb?.let { "${it.code} · ${it.name}" } ?: "Loose pages"
                    Scope.All, Scope.Everything -> "${state.active.code} · ${state.active.name}"
                }
                val (bytes, name, mime) = when (format) {
                    ExportFormat.Pdf -> Triple(
                        state.exporter.pdf(title, items, contents = sc != Scope.Page, paper = paper, highlightOverlap = state.prefs.highlighterOverlap),
                        exportName(what, "pdf"), format.mime,
                    )
                    ExportFormat.Png -> {
                        val item = items[0]
                        val imgs = HashMap<String, ImageBitmap?>()
                        for (im in item.objects.images) if (im.asset !in imgs) imgs[im.asset] = state.repo.readAsset(im.asset)?.let { decode(it) }
                        Triple(renderPagePng(item, paper, tm, faces, imgs, density, state.prefs.highlighterOverlap), exportName(what, "png"), format.mime)
                    }
                    ExportFormat.Markdown -> {
                        val (b, zipped) = state.exporter.markdown(
                            items,
                            folderName = { n -> n?.let { exportName("${it.code} ${it.name}", "").removeSuffix(".").substringAfter("Signotes ") } ?: "XX Loose pages" },
                            fileName = { it -> exportName("${it.pid} ${it.page.title}", "").removeSuffix(".").substringAfter("Signotes ") },
                        )
                        if (zipped) Triple(b, exportName("$what Markdown", "zip"), "application/zip") else Triple(b, exportName(what, "md"), format.mime)
                    }
                    ExportFormat.Signotes -> Triple(
                        sealed(
                            state.exporter.signotes(
                                if (sc == Scope.All) "all" else sc.name.lowercase(), items,
                                state.folders.value, state.notebooks.value, state.groups.value, state.links.value,
                            ),
                        ),
                        exportName(what, "signotes"), format.mime,
                    )
                }
                message = "Choose where to save…"
                withContext(Dispatchers.Main) { save(name, mime, bytes) }
            } catch (e: Exception) {
                busy = false
                message = "Export failed: ${e.message ?: e::class.simpleName}"
            }
        }
    }

    SgDialog("Export", { if (!busy) state.exportRequest = null }, width = 540.dp) {
        Txt("What", size = 12.sp, color = Sg.mute)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Scope.entries.forEach { s ->
                val label = if (s == Scope.All) "${state.active.code} constellation" else s.label
                SqButton(label, { sc = s }, selected = sc == s, size = 12.sp)
            }
        }
        when (sc) {
            Scope.Page -> {
                val p = pageId?.let { data.pageById[it] }
                Row(
                    Modifier.fillMaxWidth().border(Sg.border, Sg.ink).clickable { pagePicker = !pagePicker }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt(p?.let { data.ids[it.id] ?: "" } ?: "", Modifier.width(130.dp), size = 12.sp, color = Sg.mute, maxLines = 1)
                    Txt(p?.title?.ifBlank { "Untitled" } ?: "Choose a page", Modifier.weight(1f), weight = FontWeight.Medium, maxLines = 1)
                    Txt(if (pagePicker) "▴" else "▾")
                }
                if (pagePicker) PagePickList(state, data) { pageId = it; pagePicker = false }
            }
            Scope.Notebook -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Txt("${pages.size} page${if (pages.size == 1) "" else "s"}, in page ID order, after a contents page.", Modifier.weight(1f), size = 12.sp, color = Sg.mute)
                NotebookPicker(nbId, data.notebooks, { nbId = it }, looseLabel = "XX · Loose pages")
            }
            Scope.All -> Txt("${data.notebooks.size} notebooks and ${data.pages.size} pages in ${state.active.code} · ${state.active.name}.", size = 12.sp, color = Sg.mute)
            Scope.Everything -> {
                val all = state.constellations.filter { !it.deleted }
                Txt(
                    "${all.size} constellation${if (all.size == 1) "" else "s"} (${all.joinToString(", ") { it.code }}), each in its own folder. " +
                        "Importing the file brings each one back as its own constellation.",
                    size = 12.sp, color = Sg.mute,
                )
            }
        }

        Txt("Format", size = 12.sp, color = Sg.mute)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ExportFormat.entries.forEach { f ->
                if ((f != ExportFormat.Png || sc == Scope.Page) && (sc != Scope.Everything || f == ExportFormat.Signotes)) SqButton(f.label, { format = f }, selected = format == f, size = 12.sp)
            }
        }
        Txt(
            when (format) {
                ExportFormat.Pdf -> "Vector ink and real text in the Geist typefaces, so it stays sharp and searchable. Long pages run over several A4 sheets." +
                    if (sc != Scope.Page) " Starts with a contents page that links to each page, plus bookmarks." else ""
                ExportFormat.Png -> "The whole page as one image, 1600 px wide."
                ExportFormat.Markdown -> "Typed text and images in reading order. Handwriting isn't included as text yet. " +
                    "Several pages, or pages with images, come as a .zip."
                ExportFormat.Signotes -> "A full copy (ink, text, images, groups and links) that Signotes can import again. Use it for backups or to move pages between devices."
            },
            size = 12.sp, color = Sg.mute,
        )
        if (format == ExportFormat.Pdf || format == ExportFormat.Png) {
            ToggleRow("Include paper", "Dots, grid or lines, as on screen.", paper, { paper = it }, Modifier.fillMaxWidth())
        }
        if (format == ExportFormat.Signotes) {
            if (mustProtect) {
                Txt("This file holds private pages, so it's encrypted with a password of its own. Importing it asks for that password.", size = 12.sp, color = Sg.mute)
            } else if (Protect.available) {
                ToggleRow("Protect with a password", "Encrypts the whole file. Importing it asks for the password.", protectOn, { protectOn = it }, Modifier.fillMaxWidth())
            } else if (privateIn) {
                Txt("Private pages are written unencrypted in this file. Keep it somewhere safe.", size = 12.sp, color = Sg.err)
            }
            if (protecting) {
                val pwKeys = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)
                Field(pw1, { pw1 = it }, Modifier.fillMaxWidth(), placeholder = "File password (at least ${Protect.MIN_LENGTH} characters)", keyboardOptions = pwKeys, password = true)
                Field(pw2, { pw2 = it }, Modifier.fillMaxWidth(), placeholder = "Repeat the password", keyboardOptions = pwKeys, password = true)
                Txt(
                    when {
                        pw1.isNotEmpty() && pw1.length < Protect.MIN_LENGTH -> "Too short."
                        pw2.isNotEmpty() && pw1 != pw2 -> "The passwords don't match."
                        else -> "Not your master password: choose one to share with whoever imports the file. It can't be recovered."
                    },
                    size = 12.sp, color = if (pwOk || pw2.isEmpty()) Sg.mute else Sg.err,
                )
            }
        }
        if (locked > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("$locked private page${if (locked == 1) " is" else "s are"} locked and will be left out.", Modifier.weight(1f), size = 12.sp, color = Sg.mute)
                SqButton("Unlock", { state.withUnlock { } }, size = 12.sp, minHeight = 34.dp)
            }
        }
        if (!fileDialogsAvailable) Txt("Saving files arrives with the iPad build.", size = 12.sp, color = Sg.err)
        message?.let { Txt(it, size = 12.sp, color = if (it.startsWith("Export failed")) Sg.err else Sg.mute) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            SqButton(if (message == "Saved.") "Done" else "Cancel", { if (!busy) state.exportRequest = null })
            SqButton("Export…", ::run, accent = true, enabled = !busy && pwOk && (pages.size > locked || sc == Scope.Everything) && fileDialogsAvailable)
        }
    }
}

/** Searchable list of every page, newest first. */
@Composable
private fun PagePickList(state: AppState, data: LibraryData, onPick: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    Field(q, { q = it.take(60) }, Modifier.fillMaxWidth(), placeholder = "Find a page", size = 13.sp)
    val f = q.trim().lowercase()
    val list = data.pages.filter { f.isEmpty() || it.title.lowercase().contains(f) || (data.ids[it.id] ?: "").lowercase().contains(f) }
        .sortedByDescending { it.updatedAt }.take(40)
    Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).border(1.dp, Sg.soft).verticalScroll(rememberScrollState())) {
        list.forEach { p ->
            Row(Modifier.fillMaxWidth().clickable { onPick(p.id) }.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(data.ids[p.id] ?: "", Modifier.width(130.dp), size = 11.sp, color = Sg.mute, maxLines = 1)
                Txt(p.title.ifBlank { "Untitled" }, Modifier.weight(1f), size = 13.sp, maxLines = 1)
                if (state.isPrivate(p)) IcoLock(Sg.ink, state.isLocked(p))
            }
        }
        if (list.isEmpty()) Txt("No pages match.", Modifier.padding(10.dp), size = 12.sp, color = Sg.mute)
    }
}

/** Settings section: back up everything, or import a Signotes file. */
@Composable
fun BackupSettings(state: AppState) {
    val open = rememberFileOpener { name, bytes -> state.importFile(name, bytes) }
    Txt("Export and import", weight = FontWeight.Bold, size = 13.sp, color = Sg.mute)
    Txt("A Signotes file is a full copy that can be imported here or on another device. Newer copies of a page replace older ones; nothing is deleted.", size = 12.sp, color = Sg.mute)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SqButton("Export…", { state.settingsOpen = false; state.exportRequest = ExportTarget.All }, size = 12.sp)
        SqButton("Import Signotes file…", open, size = 12.sp, enabled = fileDialogsAvailable)
    }
}

/** Result of an import. */
@Composable
fun ImportResultDialog(state: AppState, message: String) {
    SgDialog("Import", { state.importMessage = null }, width = 440.dp) {
        Txt(message, size = 13.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            SqButton("Done", { state.importMessage = null }, selected = true)
        }
    }
}
