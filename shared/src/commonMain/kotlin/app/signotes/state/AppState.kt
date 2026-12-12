package app.signotes.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.signotes.data.Constellation
import app.signotes.data.ConstellationStore
import app.signotes.data.MAIN_CONSTELLATION
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import app.signotes.data.FolderEntity
import app.signotes.data.GroupEntity
import app.signotes.data.LinkEntity
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.data.Prefs
import app.signotes.data.PrefsStore
import app.signotes.data.Kdf
import app.signotes.data.LockSettings
import app.signotes.data.Repository
import app.signotes.data.Sha256
import app.signotes.data.View
import app.signotes.map.MapState
import app.signotes.model.Paper
import app.signotes.platform.Biometrics
import app.signotes.platform.Crypto
import app.signotes.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import app.signotes.ink.InkIndex
import app.signotes.ink.InkLine
import app.signotes.ink.recognise
import app.signotes.ink.recogniseWithStrokes
import app.signotes.platform.Handwriting
import app.signotes.sync.GraphError
import app.signotes.sync.KeyConflict
import app.signotes.sync.KeysFile
import app.signotes.sync.OneDrive
import app.signotes.sync.SignInRequired
import app.signotes.sync.SyncConfig
import app.signotes.sync.SyncEngine
import app.signotes.sync.SyncHost
import app.signotes.sync.SyncStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** PBKDF2 rounds for the master password. Plain-Kotlin SHA-256, so kept moderate. */
const val KDF_ITERATIONS = 60_000

/** Short public fingerprint of a master key (first 16 hex digits of its SHA-256). */
fun keyIdOf(k: ByteArray): String = Sha256.hex(k).take(16)

enum class LockMode { Set, Change, Unlock }

/** What the sync indicator shows. */
sealed class SyncStatus {
    data object Off : SyncStatus()
    data class Idle(val at: Long, val waiting: Int = 0) : SyncStatus()
    data class Running(val text: String) : SyncStatus()
    data class Error(val message: String) : SyncStatus()
    data class Offline(val detail: String) : SyncStatus()
}

/** Asks the UI to show the lock dialog; [then] runs after a successful unlock or set. */
class LockDialogRequest(val mode: LockMode, val then: (() -> Unit)? = null)

/** What the export dialog starts with. */
sealed class ExportTarget {
    data class Page(val id: String) : ExportTarget()
    data class Notebook(val id: String) : ExportTarget()
    data object All : ExportTarget()
}

/** App-wide singletons. Created on first use, shared by every platform entry point. */
object AppGraph {
    val scope: CoroutineScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    val state: AppState by lazy { AppState(scope) }
    /** The active constellation's library. */
    val repo: Repository get() = state.repo
}

/**
 * Navigation, open tabs and settings. Everything that should survive a restart lives in [prefs],
 * which is written to disk on every change, so the app reopens exactly where it was left.
 */
class AppState(private val scope: CoroutineScope) {
    var prefs by mutableStateOf(PrefsStore.load())
        private set

    // ---- constellations ----

    /** Every constellation (the registry), Main first; deleted ones are kept as tombstones for sync. */
    var constellations by mutableStateOf(ConstellationStore.load())
        private set

    /** Open libraries: the loaded constellations (and any opened briefly for sync or a move). */
    private val repos = HashMap<String, Repository>()

    private fun openRepo(c: Constellation): Repository = repos.getOrPut(c.id) { openLibrary(c) }

    /** Opens [c]'s library (not kept in [repos]: close it when done, unless it was already open). */
    private fun openLibrary(c: Constellation): Repository =
        Repository.open(c.localRoot, c.dbFile).also { r -> r.keyProvider = { masterKey }; r.allPrivate = c.isPrivate }

    /** Runs [block] on [c]'s library: the open one, or one opened for the call and closed after. */
    private suspend fun <T> withLibrary(c: Constellation, block: suspend (Repository) -> T): T {
        val open = repos[c.id]
        val r = open ?: openLibrary(c)
        try { return block(r) } finally { if (open == null) r.close() }
    }

    /** The constellation on screen. Its library is [repo]. */
    // A private constellation never opens locked at start: the app starts in Main instead.
    var activeId by mutableStateOf(
        prefs.activeConstellation.takeIf { id -> constellations.any { it.id == id && !it.deleted && !it.isPrivate } } ?: MAIN_CONSTELLATION,
    )
        private set

    val active: Constellation get() = constellation(activeId) ?: constellations.first { it.isMain }

    fun constellation(id: String?): Constellation? = constellations.firstOrNull { it.id == id && !it.deleted }

    /** The active constellation's library. */
    var repo: Repository by mutableStateOf(openRepo(active))
        private set

    private val _notebooks = MutableStateFlow<List<NotebookEntity>>(emptyList())
    private val _pages = MutableStateFlow<List<PageEntity>>(emptyList())
    private val _groups = MutableStateFlow<List<GroupEntity>>(emptyList())
    private val _folders = MutableStateFlow<List<FolderEntity>>(emptyList())
    private val _links = MutableStateFlow<List<LinkEntity>>(emptyList())
    val notebooks: StateFlow<List<NotebookEntity>> = _notebooks
    val pages: StateFlow<List<PageEntity>> = _pages
    val groups: StateFlow<List<GroupEntity>> = _groups
    val folders: StateFlow<List<FolderEntity>> = _folders
    val links: StateFlow<List<LinkEntity>> = _links

    private var collectJob: Job? = null

    /** Follows [r]'s tables into the lists above. */
    private fun attach(r: Repository) {
        collectJob?.cancel()
        collectJob = scope.launch {
            launch { r.notebooks.collect { _notebooks.value = it } }
            launch { r.pages.collect { _pages.value = it } }
            launch { r.groups.collect { _groups.value = it } }
            launch { r.folders.collect { _folders.value = it } }
            launch { r.links.collect { _links.value = it } }
        }
    }

    /** Constellations open as map tabs, in tab order (the active one is always among them). */
    val loadedIds: List<String>
        get() {
            val ids = prefs.loadedConstellations.filter { id -> constellation(id) != null }
            return if (activeId in ids) ids else ids + activeId
        }

    /** Asks before loading another constellation to open one of its pages (a tab or a link). */
    var constellationPrompt by mutableStateOf<Pair<String, String>?>(null)

    /** Message after a move between constellations, shown once. */
    var constellationMessage by mutableStateOf<String?>(null)

    /** Desktop Ctrl+K: the constellation quick switcher. */
    var quickSwitcher by mutableStateOf(false)

    /** Map layout and camera. Shared by the map screen and the landing page background. */
    val map: MapState by lazy { MapState(this) }

    var saveState by mutableStateOf(SaveState.Saved)
        private set

    var settingsOpen by mutableStateOf(false)

    /** Keyboard shortcuts of the open page; set by the page screen while it shows. */
    var pageKeys: app.signotes.ui.PageKeys? = null

    private val editors = HashMap<String, PageEditor>()

    /** The screen to show. First launch → landing; otherwise the last view. */
    val view: View
        get() {
            val p = prefs
            if (!p.firstLaunchDone) return View.Landing
            if (p.lastView == View.Page && p.activePageId == null) return p.homeView
            return p.lastView
        }

    fun updatePrefs(change: (Prefs) -> Prefs) {
        prefs = change(prefs)
        PrefsStore.save(prefs)
    }

    // ---- navigation ----

    fun go(v: View) = updatePrefs {
        it.copy(
            lastView = v,
            homeView = if (v == View.Open || v == View.Library) v else it.homeView,
            firstLaunchDone = true,
        )
    }

    fun goHome() = go(View.Landing)

    /**
     * Where the next page opened from the map came from (root pixels), so the view transition can
     * zoom out of that tile and back into it. Set by the map; matched by page id.
     */
    var zoomFrom by mutableStateOf<Pair<String, androidx.compose.ui.geometry.Offset>?>(null)

    /**
     * The notebook tile just tapped on the map (its rectangle in root pixels), so entering the
     * notebook can morph that tile into the notebook badge at the bottom left. Matched by notebook id.
     */
    var nbMorph by mutableStateOf<Pair<String, androidx.compose.ui.geometry.Rect>?>(null)

    /** Mouse back button (desktop): one level up. Page → map or list; inside a notebook → library; map → landing. */
    fun navBack() {
        when {
            view == View.Page -> backFromPage()
            view == View.Library && prefs.openNotebookId != null -> enterNotebook(null)
            view != View.Landing -> goHome()
        }
    }

    /** Mouse forward button (desktop): one level down. Landing → map; map or list → the page opened last. */
    fun navForward() {
        when (view) {
            View.Landing -> go(prefs.homeView.takeIf { it == View.Open || it == View.Library } ?: View.Library)
            View.Library, View.Open -> (prefs.activePageId ?: prefs.tabs.lastOrNull())?.let { openPage(it) }
            View.Page -> Unit
        }
    }

    /** Back arrow in the page view: returns to the Library or Open list behind the page. */
    fun backFromPage() = go(prefs.homeView)

    fun editor(pageId: String): PageEditor {
        @Suppress("UNUSED_VARIABLE") val rev = syncRevision // recompose with a fresh editor after sync changes a page
        editors[pageId]?.let { if (it.locked && unlocked) editors.remove(pageId) else return it }
        return PageEditor(pageId, repo, scope) {
            saveState = it
            if (it == SaveState.Saved) { requestSync(); inkIndex.touched(pageId) }
        }.also { ed ->
            ed.onStrokeAdded = { s -> if (prefs.autoConvert && s.tool == app.signotes.model.Tool.Pen && inkModelReady) autoConvertLater(ed, s) }
            ed.load()
            editors[pageId] = ed
        }
    }

    /** Opens a page in a tab; a locked private page asks for the master password first. */
    fun openPage(id: String) {
        val p = pages.value.firstOrNull { it.id == id }
        if (p == null) {
            // A page of another constellation (a tab left open there): switch to it, asking first if it isn't loaded.
            val owner = prefs.tabOwners[id]?.takeIf { it != activeId && constellation(it) != null }
            if (owner != null) {
                if (owner in loadedIds) switchConstellation(owner) { openPage(id) }
                else constellationPrompt = owner to id
                return
            }
            // A linked page in another constellation (a ghost tile): ask, then load it and open the page.
            foreignPages[id]?.let { f ->
                if (f.constellationId in loadedIds && !f.locked) switchConstellation(f.constellationId) { openPage(id) }
                else constellationPrompt = f.constellationId to id
                return
            }
        }
        withUnlock(needed = p != null && isLocked(p)) { showPage(id) }
    }

    private fun showPage(id: String) {
        val title = pages.value.firstOrNull { it.id == id }?.title ?: ""
        updatePrefs {
            it.copy(
                tabs = if (id in it.tabs) it.tabs else it.tabs + id,
                activePageId = id,
                lastView = View.Page,
                firstLaunchDone = true,
                tabOwners = it.tabOwners + (id to activeId),
                tabTitles = it.tabTitles + (id to title),
            )
        }
    }

    /** A tab's label: its title, or for a page of another constellation "CODE · title" as last seen. */
    fun tabLabel(id: String, pg: PageEntity?): String {
        if (pg != null) return pg.title
        val owner = prefs.tabOwners[id]?.let { constellation(it) }
        val t = prefs.tabTitles[id]?.ifBlank { "Untitled" } ?: return "…"
        return if (owner != null && owner.id != activeId) "${owner.code} · $t" else t
    }

    /** Whether a tab belongs to a constellation other than the one on screen (drawn greyed). */
    fun tabElsewhere(id: String): Boolean = pages.value.none { it.id == id } && prefs.tabOwners[id]?.let { it != activeId } == true

    /** New page: into the given notebook, or loose when null. */
    fun newPage(notebookId: String?) {
        scope.launch {
            val p = repo.createPage(notebookId, prefs.defaultPaper)
            openPage(p.id)
        }
    }

    fun closeTab(id: String) {
        editors.remove(id)?.let { ed -> scope.launch { ed.flush() } }
        updatePrefs {
            val i = it.tabs.indexOf(id)
            val tabs = it.tabs - id
            // The next active tab must be a page of the constellation on screen.
            val here = tabs.filter { t -> it.tabOwners[t] == null || it.tabOwners[t] == activeId }
            val active = if (it.activePageId == id) here.getOrNull(here.indexOfFirst { t -> tabs.indexOf(t) >= i }.takeIf { k -> k >= 0 } ?: here.lastIndex) else it.activePageId
            it.copy(
                tabs = tabs,
                tabOwners = it.tabOwners - id,
                tabTitles = it.tabTitles - id,
                activePageId = active,
                lastView = if (active == null && it.lastView == View.Page) it.homeView else it.lastView,
            )
        }
    }

    fun closeAllTabs() {
        val all = editors.values.toList()
        editors.clear()
        scope.launch { all.forEach { it.flush() } }
        updatePrefs {
            it.copy(tabs = emptyList(), tabOwners = emptyMap(), tabTitles = emptyMap(), activePageId = null, lastView = if (it.lastView == View.Page) it.homeView else it.lastView)
        }
    }

    /** Called when the app goes to the background or the window closes. */
    suspend fun flushAll() {
        // Text being typed stays open (sync and autosave mustn't take the cursor away): its text is saved as is.
        editors.values.toList().forEach { it.checkpointText(); it.flush() }
    }

    fun flushAllAsync() {
        scope.launch { flushAll() }
    }

    // ---- pages ----

    /** Reads the stored page, applies [change], writes it back: never overwrites newer fields with stale ones. */
    fun patchPage(id: String, change: (PageEntity) -> PageEntity) {
        scope.launch {
            val current = repo.page(id) ?: return@launch
            repo.updatePage(change(current))
        }
    }

    fun deletePage(p: PageEntity) {
        scope.launch {
            repo.deletePage(p)
            closeTab(p.id)
        }
    }

    // ---- notebooks ----

    /**
     * Creates or updates a notebook. [folderId] is the chosen folder (null = none);
     * [newFolderName] creates a folder first and puts the notebook in it.
     */
    fun saveNotebook(
        existing: NotebookEntity?, name: String, code: String, sub: String, desc: String, colour: String,
        folderId: String? = existing?.folderId, newFolderName: String? = null, priv: Boolean = existing?.isPrivate ?: false,
    ) {
        scope.launch {
            val id = if (existing == null) {
                repo.createNotebook(name, code, sub, desc, colour).id
            } else {
                repo.updateNotebook(existing.copy(name = name.ifBlank { existing.name }, code = code, subheading = sub, description = desc, colour = colour))
                existing.id
            }
            val folder = if (!newFolderName.isNullOrBlank()) repo.createFolder(newFolderName.trim()).id else folderId
            if (folder != existing?.folderId) repo.setNotebookFolder(id, folder)
            if (priv != (existing?.isPrivate ?: false)) setNotebookPrivate(id, priv)
        }
    }

    /** Deletes a notebook; its pages become loose. A private notebook's pages are decrypted first. */
    fun deleteNotebook(nb: NotebookEntity) = withUnlock(needed = nb.isPrivate && Crypto.available) {
        scope.launch {
            val pgs = if (nb.isPrivate) repo.pagesOfNotebook(nb.id) else emptyList()
            pgs.forEach { pg -> editors[pg.id]?.let { it.endTextEdit(); it.flush() } }
            repo.deleteNotebook(nb)
            pgs.forEach { if (!it.isPrivate) convert(it.id, false) }
            updatePrefs {
                it.copy(
                    openNotebookId = it.openNotebookId.takeIf { id -> id != nb.id },
                    newPagesNotebookId = it.newPagesNotebookId.takeIf { id -> id != nb.id },
                )
            }
        }
    }

    val defaultPaper: Paper get() = Paper.of(prefs.defaultPaper)

    // ---- map ----

    /** Notebook the map is inside, or null for the whole library. */
    val mapScene: String? get() = prefs.openNotebookId?.takeIf { id -> notebooks.value.any { it.id == id } }

    /**
     * Opens a notebook's map scene; a private one asks for the master password first.
     * Opening a shelved notebook takes it off the shelf.
     */
    fun enterNotebook(id: String?) {
        val nb = id?.let { i -> notebooks.value.firstOrNull { it.id == i } }
        withUnlock(needed = nb != null && isLocked(nb)) {
            if (nb != null && nb.shelved) unshelveNotebook(nb.id)
            updatePrefs { it.copy(openNotebookId = id) }
        }
    }

    // ---- shelf ----

    /** Archives a notebook: it leaves the map and the tree (its pages stay openable from tabs and Open). */
    fun shelveNotebook(id: String) {
        if (prefs.openNotebookId == id) updatePrefs { it.copy(openNotebookId = null) }
        scope.launch { repo.setNotebookShelved(id, true) }
    }

    /** Back on the map, at world position ([x], [y]) of the library map if given. */
    fun unshelveNotebook(id: String, x: Float? = null, y: Float? = null) {
        scope.launch {
            if (x != null && y != null) repo.setNotebookPos(id, x, y)
            repo.setNotebookShelved(id, false)
        }
    }

    /** "folder:<id>" or "group:<id>": the map opens its rename dialog once it exists. */
    var renameRequest by mutableStateOf<String?>(null)

    /** Docking two notebooks: a new folder holding both. */
    fun createFolderWith(notebookIds: List<String>) {
        scope.launch {
            val f = repo.createFolder("New folder")
            notebookIds.forEach { repo.setNotebookFolder(it, f.id) }
            renameRequest = "folder:${f.id}"
        }
    }

    /** Docking two pages: a new group holding both, in a colour not yet used in that notebook. */
    fun createGroupWith(notebookId: String, pageIds: List<String>) {
        scope.launch {
            val used = groups.value.filter { it.notebookId == notebookId }.map { it.colour.uppercase() }.toSet()
            val colour = app.signotes.data.NOTEBOOK_COLOURS.firstOrNull { it.uppercase() !in used } ?: app.signotes.data.NOTEBOOK_COLOURS[3]
            val g = repo.createGroup(notebookId, "New group", colour)
            pageIds.forEach { repo.setPageGroup(it, g.id) }
            renameRequest = "group:${g.id}"
        }
    }

    fun createFolder(name: String, thenAssign: String? = null) {
        scope.launch {
            val f = repo.createFolder(name)
            if (thenAssign != null) repo.setNotebookFolder(thenAssign, f.id)
        }
    }

    fun renameFolder(id: String, name: String) { scope.launch { repo.renameFolder(id, name) } }
    fun deleteFolder(id: String) { scope.launch { repo.deleteFolder(id) } }
    fun setNotebookFolder(id: String, folderId: String?) { scope.launch { repo.setNotebookFolder(id, folderId) } }

    fun createGroup(notebookId: String, name: String, colour: String) { scope.launch { repo.createGroup(notebookId, name, colour) } }
    fun updateGroup(id: String, name: String, colour: String) { scope.launch { repo.updateGroup(id, name, colour) } }
    fun deleteGroup(id: String) { scope.launch { repo.deleteGroup(id) } }

    // ---- links ----

    fun linkPages(a: String, b: String) { scope.launch { repo.link(a, b) } }

    // ---- declutter ----

    /**
     * Empty untitled pages: no title, subheading or tags, nothing saved on them, not open with
     * unsaved work, and no links. [all] = everywhere in this constellation; otherwise the map on
     * screen ([scene]: a notebook's pages, or null for the loose pages).
     */
    suspend fun clutter(all: Boolean, scene: String?): List<PageEntity> {
        val linked = links.value.flatMap { listOf(it.pageA, it.pageB) }.toSet()
        return pages.value.filter { p ->
            (all || p.notebookId == scene) &&
                isUntitled(p.title) && p.subheading.isBlank() && (p.tags.isBlank() || p.tags == "[]") &&
                p.id !in linked &&
                editors[p.id]?.let { it.isEmpty && !it.dirty } != false
        }.filter { !repo.hasContent(it.id) }
    }

    /** A page title nobody has typed: blank, or the "Untitled page" new pages start with. */
    private fun isUntitled(t: String) = t.isBlank() || t.trim().equals("Untitled page", true) || t.trim().equals("Untitled", true)

    /** Deletes the pages [clutter] found (each is kept as a tombstone so the delete syncs). */
    fun declutter(found: List<PageEntity>) {
        scope.launch {
            found.forEach { p -> repo.deletePage(p); closeTab(p.id) }
        }
    }
    fun unlinkPages(a: String, b: String) {
        scope.launch {
            repo.unlink(a, b)
            // A link into another constellation is kept on both sides: remove the other copy too.
            val f = foreignPages[a] ?: foreignPages[b]
            f?.let { constellation(it.constellationId) }?.let { c -> try { withLibrary(c) { it.unlink(a, b) } } catch (_: Exception) { } }
        }
    }

    /** Makes a new page in the same notebook, links it to [fromPageId] and opens it. */
    fun newLinkedPage(fromPageId: String) {
        scope.launch {
            val from = repo.page(fromPageId) ?: return@launch
            val p = repo.createPage(from.notebookId, prefs.defaultPaper)
            repo.link(fromPageId, p.id)
            openPage(p.id)
        }
    }

    // ---- swatch groups ----

    /** Swatch groups, creating the default group from the old swatch list the first time. */
    val swatchGroups: List<app.signotes.data.SwatchGroup>
        get() = prefs.swatchGroups.ifEmpty { listOf(app.signotes.data.SwatchGroup("Default", prefs.swatches)) }

    val activeSwatches: List<Int>
        get() = swatchGroups.getOrNull(prefs.activeSwatchGroup)?.colors ?: swatchGroups.first().colors

    fun setSwatchGroups(groups: List<app.signotes.data.SwatchGroup>, active: Int) =
        updatePrefs { it.copy(swatchGroups = groups, activeSwatchGroup = active.coerceIn(0, (groups.size - 1).coerceAtLeast(0))) }

    /** Replaces the colours of the active group. */
    fun setActiveSwatches(colors: List<Int>) {
        val gs = swatchGroups.toMutableList()
        val i = prefs.activeSwatchGroup.coerceIn(0, gs.size - 1)
        gs[i] = gs[i].copy(colors = colors.take(12))
        setSwatchGroups(gs, i)
    }

    fun movePageToNotebook(pageId: String, notebookId: String?) = movePageTo(pageId, notebookId, null, keepGroup = true)
    fun setPageGroup(pageId: String, groupId: String?) { scope.launch { repo.setPageGroup(pageId, groupId) } }

    /**
     * Moves a page into a notebook (if needed) and then into a group of that notebook (or none).
     * If the move changes whether the page is private, its files are re-encrypted or decrypted,
     * which needs the master password when locked.
     */
    fun movePageTo(pageId: String, notebookId: String?, groupId: String?, keepGroup: Boolean = false) {
        val p = pages.value.firstOrNull { it.id == pageId } ?: return
        val before = isPrivate(p)
        val after = active.isPrivate || p.isPrivate || (notebookId != null && notebooks.value.firstOrNull { it.id == notebookId }?.isPrivate == true)
        withUnlock(needed = before != after && Crypto.available) {
            scope.launch {
                editors[pageId]?.let { it.endTextEdit(); it.flush() }
                if (p.notebookId != notebookId) repo.setPageNotebook(pageId, notebookId)
                if (notebookId != null && !keepGroup) repo.setPageGroup(pageId, groupId)
                if (before != after) convert(pageId, after)
            }
        }
    }

    // ---- OneDrive sync ----

    val syncStore = SyncStore()
    private val drive by lazy { OneDrive(syncStore) }

    var syncAccount by mutableStateOf(syncStore.account())
        private set
    var syncStatus by mutableStateOf<SyncStatus>(if (syncStore.account() != null) SyncStatus.Idle(syncStore.loadState().lastSync) else SyncStatus.Off)
        private set

    /** Set when OneDrive holds a different master password than this device. */
    var keyConflict by mutableStateOf<KeysFile?>(null)
        private set

    /** Bumped when sync changed pages, so open pages reload. */
    var syncRevision by mutableStateOf(0)
        private set

    private var foreground = true
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val syncDispatcher = Dispatchers.Default.limitedParallelism(1)
    private var syncJob: Job? = null
    private var syncAgain = false
    private var syncDebounce: Job? = null

    val syncReady: Boolean get() = SyncConfig.configured && syncAccount != null

    private val syncHost = object : SyncHost {
        override val lock: LockSettings? get() = prefs.lock
        override fun adoptLock(k: KeysFile) {
            val mine = prefs.lock
            val sameKey = mine != null && mine.keyId == k.keyId
            updatePrefs {
                it.copy(lock = LockSettings(
                    salt = k.salt, iterations = k.iterations, verifier = k.verifier, wrappedKey = k.wrappedKey,
                    bioBlob = if (sameKey) mine?.bioBlob else null,
                    autoLockMinutes = mine?.autoLockMinutes ?: 5, lockOnLeave = mine?.lockOnLeave ?: true,
                    keyId = k.keyId, changedAt = k.changedAt,
                ))
            }
        }
        override fun busy(pageId: String): Boolean = editors[pageId]?.dirty == true
        override fun progress(text: String) { syncStatus = SyncStatus.Running(text) }
    }

    /** Opens Microsoft sign-in in the browser, then syncs. */
    fun signInOneDrive() {
        scope.launch {
            syncStatus = SyncStatus.Running("Signing in…")
            try {
                syncAccount = drive.signIn()
                syncStatus = SyncStatus.Idle(0)
                syncNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                syncStatus = SyncStatus.Error(e.message ?: "Sign-in failed.")
            }
        }
    }

    /** Forgets the account here; notes on this device and in OneDrive stay. */
    fun signOutOneDrive() {
        syncJob?.cancel()
        drive.signOut()
        syncAccount = null
        keyConflict = null
        syncStatus = SyncStatus.Off
    }

    /** When something last asked for a sync (an edit was saved). */
    private var lastChange = 0L

    /**
     * Syncs once the app has been idle for [SYNC_IDLE_MS]: no pen, touch, mouse button or key, and no
     * new edit. So writing never triggers a sync mid-stroke; it runs after you pause.
     */
    fun requestSync() {
        if (!syncReady) return
        lastChange = Platform.nowMillis()
        if (syncDebounce?.isActive == true) return // already waiting: it re-checks the idle time
        syncDebounce = scope.launch { waitForIdle(); syncNow() }
    }

    /** Returns once there has been no input and no edit for [SYNC_IDLE_MS]. */
    private suspend fun waitForIdle() {
        while (true) {
            val quiet = Platform.nowMillis() - maxOf(lastInput, lastChange)
            if (quiet >= SYNC_IDLE_MS) return
            delay(SYNC_IDLE_MS - quiet + 50)
        }
    }

    /**
     * One sync, waiting until it's done (background sync calls this). True if it finished
     * or there was nothing to do; false to try again later.
     */
    suspend fun syncOnce(all: Boolean = false): Boolean {
        if (!syncReady || keyConflict != null) return true
        syncJob?.let { if (it.isActive) { it.join(); if (!all) return syncStatus !is SyncStatus.Offline } }
        runSync(all)
        return syncStatus !is SyncStatus.Offline
    }

    private var syncAllAgain = false

    /**
     * Syncs the loaded constellations (Main always, for the master password), or with [all] every
     * constellation: the Sync button, closing the app, idle time. The registry syncs every time.
     */
    fun syncNow(all: Boolean = false) {
        if (!syncReady || keyConflict != null) return
        if (syncJob?.isActive == true) { syncAgain = true; syncAllAgain = syncAllAgain || all; return }
        syncJob = scope.launch {
            var everything = all
            do {
                syncAgain = false
                runSync(everything)
                everything = syncAllAgain
                syncAllAgain = false
            } while (syncAgain)
        }
    }

    private suspend fun runSync(all: Boolean = false) {
        flushAll()
        syncStatus = SyncStatus.Running("Syncing…")
        try {
            withContext(syncDispatcher) { syncRegistry() }
            val targets = constellations.filter { !it.deleted && (all || it.isMain || it.id in loadedIds) }
                .sortedBy { if (it.isMain) 0 else 1 }
            var waiting = 0
            for (c in targets) {
                val open = repos[c.id]
                val r = open ?: openLibrary(c)
                try {
                    val store = if (c.isMain) syncStore else SyncStore(c.syncDir)
                    val report = withContext(syncDispatcher) { SyncEngine(r, drive, store, syncHost, c.remoteDir).run() }
                    waiting += report.waiting
                    for (id in report.changedPages) editors.remove(id)?.retire()
                    if (c.id == activeId && report.changedPages.isNotEmpty()) {
                        syncRevision++
                        inkIndex.reload(report.changedPages)
                    }
                    refreshCounts(c.id, r)
                } finally {
                    if (open == null) r.close()
                }
            }
            withContext(syncDispatcher) { syncRegistry() }
            syncStatus = SyncStatus.Idle(Platform.nowMillis(), waiting)
        } catch (e: CancellationException) {
            throw e
        } catch (e: KeyConflict) {
            keyConflict = e.remote
            syncStatus = SyncStatus.Error("Your devices use different master passwords. Join them in Settings → OneDrive sync.")
        } catch (e: app.signotes.sync.KeyUnknown) {
            syncStatus = SyncStatus.Error(e.message ?: "")
        } catch (e: SignInRequired) {
            syncStatus = SyncStatus.Error(e.message ?: "Sign in to OneDrive again.")
        } catch (e: GraphError) {
            syncStatus = SyncStatus.Error(e.message ?: "OneDrive error.")
        } catch (e: Exception) {
            syncStatus = SyncStatus.Offline(e.message ?: e::class.simpleName ?: "")
        }
    }

    /**
     * Joins this device to the master password already in OneDrive: checks [password] against it,
     * re-encrypts this device's private pages with that key, and resumes sync.
     */
    suspend fun joinRemotePassword(password: String): Boolean {
        val r = keyConflict ?: return false
        val d = withContext(Dispatchers.Default) { Kdf.pbkdf2(password.encodeToByteArray(), Kdf.unhex(r.salt), r.iterations, 32) }
        if (Sha256.hex(d) != r.verifier) return false
        val newKey = if (Crypto.available && r.wrappedKey.isNotEmpty()) Crypto.open(d, Kdf.unhex(r.wrappedKey)) ?: return false else ByteArray(32)
        val oldKey = masterKey ?: return false
        flushAll()
        editors.values.forEach { it.retire() }
        editors.clear()
        if (Crypto.available) for (c in constellations.filter { !it.deleted }) {
            val open = repos[c.id]
            val r = open ?: openLibrary(c)
            try { r.rekey(oldKey, newKey) } finally { if (open == null) r.close() }
        }
        Biometrics.forget()
        syncHost.adoptLock(r)
        updatePrefs { p -> p.copy(lock = p.lock?.copy(bioBlob = null)) }
        masterKey = newKey
        keyConflict = null
        syncRevision++
        syncNow()
        return true
    }

    // ---- handwriting (milestone 7) ----

    /** Recognised text per page, lowercased, for search. */
    var inkText by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** Handwriting index of the active constellation (a new one on every switch). */
    var inkIndex: InkIndex = newInkIndex(repo)
        private set

    private fun newInkIndex(r: Repository) = InkIndex(r, scope, { prefs.inkLang }, { prefs.inkRecognition }) { inkText = it }

    var inkModelReady by mutableStateOf(false)
        private set
    var inkDownloading by mutableStateOf(false)
        private set
    var inkMessage by mutableStateOf<String?>(null)

    /** Recognised text of a page, unless it's locked. */
    fun inkTextOf(p: PageEntity): String = if (isLocked(p)) "" else inkText[p.id] ?: ""

    /** Downloads the handwriting model for the chosen language (about 20 MB, once). */
    fun downloadInkModel(then: (() -> Unit)? = null) {
        if (inkDownloading) return
        scope.launch {
            inkDownloading = true
            inkMessage = null
            val ok = Handwriting.download(prefs.inkLang)
            inkDownloading = false
            inkModelReady = ok
            inkIndex.setModelReady(ok)
            if (ok) { inkIndex.refresh(repo.allPages()); then?.invoke() }
            else inkMessage = "Couldn't download the handwriting model. Check the connection and try again."
        }
    }

    fun setInkLang(tag: String) {
        updatePrefs { it.copy(inkLang = tag) }
        scope.launch {
            inkModelReady = Handwriting.isReady(tag)
            inkIndex.setModelReady(inkModelReady)
            inkIndex.refresh(repo.allPages())
        }
    }

    fun setInkRecognition(on: Boolean) {
        updatePrefs { it.copy(inkRecognition = on) }
        if (on) scope.launch { inkIndex.refresh(repo.allPages()) }
    }

    // Auto-convert: pen strokes since the last pause, converted together.
    private var autoJob: Job? = null
    private var autoEditor: PageEditor? = null
    private val autoIds = ArrayList<String>()

    /** Pause after the last pen stroke before writing turns into text. */
    private val AUTO_PAUSE_MS = 1_500L

    private fun autoConvertLater(ed: PageEditor, s: app.signotes.model.Stroke) {
        if (autoEditor !== ed) { autoIds.clear(); autoEditor = ed }
        autoIds += s.id
        autoJob?.cancel()
        autoJob = scope.launch {
            delay(AUTO_PAUSE_MS)
            // Ids stay queued until converted, so a new stroke mid-recognition just widens the next batch.
            val ids = autoIds.toSet()
            val batch = ed.strokes.filter { it.id in ids }
            if (batch.isEmpty()) { autoIds.removeAll(ids); return@launch }
            val found = recogniseWithStrokes(prefs.inkLang, batch) ?: return@launch
            autoIds.removeAll(ids)
            if (found.isEmpty()) return@launch
            val p = prefs
            // The text takes the pen's colour and the current text formatting.
            val template = app.signotes.model.TextBox("", 0f, 0f, 0f, p.textSize, batch.first().color, "", p.textFont, p.textBold, p.textItalic, p.textUnderline, p.textStrike)
            ed.insertRecognised(found.flatMap { it.second }, found.map { it.first }, template)
        }
    }

    fun setAutoConvert(on: Boolean) = updatePrefs { it.copy(autoConvert = on) }

    /** Recognises the selected ink of [editor], line by line. Null if recognition isn't available. */
    suspend fun recogniseSelection(editor: PageEditor): List<InkLine>? {
        if (!inkModelReady) return null
        return recognise(prefs.inkLang, editor.selectedStrokes)
    }

    // ---- export / import ----

    /** Export and import work on the active constellation. */
    val exporter: app.signotes.export.Exporter get() = app.signotes.export.Exporter(repo, active.code, active.id)

    /**
     * A Signotes file of whole constellations: constellations.json plus one folder per constellation
     * (constellations/<CODE>/ with library.json, pages and assets). Locked private pages are left out.
     * Returns the file, how many pages went in, and whether any of them is private.
     */
    suspend fun constellationArchive(ids: List<String>): Triple<ByteArray, Int, Boolean> {
        flushAll()
        val list = ids.mapNotNull { constellation(it) }
        val zip = app.signotes.export.ZipWriter()
        var total = 0
        var anyPrivate = false
        for (c in list) withLibrary(c) { r ->
            val ex = app.signotes.export.Exporter(r, c.code, c.id)
            val nbs = r.allNotebooks().filter { !it.deleted }
            val pgs = r.allPages().filter { !it.deleted }
            val items = ex.load(pgs, app.signotes.model.PageIds.compute(pgs, nbs), nbs)
            if (!anyPrivate) anyPrivate = items.any { r.effectivelyPrivate(it.page) }
            ex.addLibrary(
                zip, "constellations/${c.code}/", "all", items,
                r.allFolders().filter { !it.deleted }, nbs, r.allGroups().filter { !it.deleted }, r.allLinks().filter { !it.deleted },
            )
            total += items.size
        }
        zip.add("constellations.json", ConstellationStore.encodeShared(list))
        zip.add("signotes.json", exporter.meta(if (list.size > 1) "everything" else "constellation", total))
        return Triple(withContext(Dispatchers.Default) { zip.finish() }, total, anyPrivate)
    }

    /**
     * Imports a constellation or Everything file: each constellation in it merges into the one with
     * the same id here, or is recreated (a clashing code gets a new one).
     */
    private fun importConstellations(name: String, parts: List<Pair<Constellation, Map<String, ByteArray>>>) {
        val needsKey = parts.any { (c, sub) -> c.isPrivate || exporter.hasPrivate(sub) } && Crypto.available
        withUnlock(needed = needsKey) {
            scope.launch {
                flushAll()
                val lines = ArrayList<String>()
                for ((c, sub) in parts) {
                    val target = constellation(c.id) ?: run {
                        val taken = constellationCodes()
                        val code = if (c.code in taken) app.signotes.data.suggestConstellationCode(c.name, taken) else c.code
                        // An id that was deleted here stays deleted: the copy comes back under a new id.
                        val id = if (constellations.any { it.id == c.id }) app.signotes.model.newId() else c.id
                        val now = Platform.nowMillis()
                        val made = Constellation(id, code, c.name, createdAt = now, updatedAt = now, isPrivate = c.isPrivate)
                        setRegistry(constellations + made)
                        if (code != c.code) lines += "${c.code} was already used here, so it is now $code."
                        made
                    }
                    val r = withLibrary(target) { lib ->
                        val res = app.signotes.export.Exporter(lib, target.code, target.id).importSignotes(sub, lib.allNotebooks().filter { !it.deleted })
                        refreshCounts(target.id, lib)
                        res
                    }
                    lines += r.error?.let { "${target.code}: $it" } ?: buildString {
                        append("${target.code} · ${target.name}: ${r.added} new page${if (r.added == 1) "" else "s"}, ${r.updated} updated")
                        if (r.skipped > 0) append(", ${r.skipped} skipped")
                        append(".")
                        if (r.renamedCodes.isNotEmpty()) append(" Notebook IDs changed: ${r.renamedCodes.joinToString("; ")}.")
                    }
                }
                importMessage = "Imported “$name”:\n" + lines.joinToString("\n")
                editors.values.forEach { it.retire() }
                editors.clear()
                syncRevision++
                inkIndex.refresh(repo.allPages())
                requestSync()
            }
        }
    }

    /** Opens the export dialog. */
    var exportRequest by mutableStateOf<ExportTarget?>(null)

    /** Result of the last import, shown once. */
    var importMessage by mutableStateOf<String?>(null)

    /** A password-protected Signotes file waiting for its password: (file name, bytes). */
    var importPasswordRequest by mutableStateOf<Pair<String, ByteArray>?>(null)

    /** Imports a .signotes file. Asks for the master password first if it holds private pages. */
    fun importFile(name: String, bytes: ByteArray) {
        if (app.signotes.export.Protect.isProtected(bytes)) {
            if (!app.signotes.export.Protect.available) { importMessage = "“$name” is password-protected, and this device can't open protected files yet."; return }
            importPasswordRequest = name to bytes
            return
        }
        scope.launch {
            val files = withContext(Dispatchers.Default) { exporter.readSignotes(bytes) }
            if (files == null) {
                importMessage = "“$name” isn't a Signotes file. Import reads .signotes files made by Export."
                return@launch
            }
            exporter.constellationParts(files)?.let { importConstellations(name, it); return@launch }
            flushAll()
            withUnlock(needed = (exporter.hasPrivate(files) || active.isPrivate) && Crypto.available) {
                scope.launch {
                    val r = exporter.importSignotes(files, notebooks.value)
                    importMessage = r.error ?: buildString {
                        append("Imported “$name”: ${r.added} new page${if (r.added == 1) "" else "s"}, ${r.updated} updated")
                        if (r.skipped > 0) append(", ${r.skipped} skipped (already up to date here)")
                        append(".")
                        if (r.renamedCodes.isNotEmpty()) append("\nNotebook IDs already in use were changed: ${r.renamedCodes.joinToString("; ")}.")
                    }
                    // Open editors may hold older copies of replaced pages.
                    editors.clear()
                    inkIndex.refresh(repo.allPages())
                }
            }
        }
    }

    // ---- private pages and the master password ----

    /** True while the master key is in memory: private pages can be opened. */
    var unlocked by mutableStateOf(false)
        private set

    private var masterKey: ByteArray? = null
    private var lastActivity = Platform.nowMillis()
    private var backgroundedAt: Long? = null

    /** The lock dialog to show, if any. */
    var lockDialog by mutableStateOf<LockDialogRequest?>(null)

    val hasPassword: Boolean get() = prefs.lock != null

    /** Desktop: borderless full screen (F11, or Settings → Display). */
    var fullscreen by mutableStateOf(false)

    /** In-app updates from GitHub Releases. */
    val updates = app.signotes.update.UpdateManager(scope, { prefs }, ::updatePrefs)

    init {
        attach(repo)
        updates.start()
        // Started in Main instead of a private constellation (see activeId): leave its page too.
        if (prefs.activeConstellation != activeId) updatePrefs { p ->
            p.copy(
                activeConstellation = activeId,
                activePageId = p.activePageId?.takeIf { (p.tabOwners[it] ?: MAIN_CONSTELLATION) == activeId },
            )
        }
        // Desktop: a full sync of every constellation after 5 minutes with no input.
        scope.launch {
            while (true) {
                delay(30_000)
                if (Platform.name == "Desktop" && !idleSynced && Platform.nowMillis() - lastActivity > 5 * 60_000L) {
                    idleSynced = true
                    syncNow(all = true)
                }
            }
        }
        // Sync: soon after start, every few minutes while open, and after changes.
        scope.launch {
            delay(3_000)
            syncNow()
            while (true) {
                delay(180_000)
                if (foreground) { waitForIdle(); syncNow() }
            }
        }
        scope.launch { pages.collect { requestSync() } }
        // Handwriting: read the cache and recognise pages whose ink changed.
        scope.launch {
            delay(2_000)
            inkIndex.refresh(repo.allPages())
            inkModelReady = inkIndex.modelReady
        }
        scope.launch { notebooks.collect { requestSync() } }
        scope.launch { groups.collect { requestSync() } }
        scope.launch { links.collect { requestSync() } }
        // Links into other constellations: find where their other ends live.
        scope.launch { links.collect { resolveForeign() } }
        scope.launch { pages.collect { resolveForeign() } }
        // Idle auto-lock.
        scope.launch {
            while (true) {
                delay(15_000)
                val mins = prefs.lock?.autoLockMinutes ?: 0
                if (unlocked && mins > 0 && Platform.nowMillis() - lastActivity > mins * 60_000L) lock()
            }
        }
    }

    /** Private if the page is, its notebook is, or the constellation on screen is. */
    fun isPrivate(p: PageEntity): Boolean =
        active.isPrivate || p.isPrivate || (p.notebookId != null && notebooks.value.firstOrNull { it.id == p.notebookId }?.isPrivate == true)

    /** Private and not unlocked: show the title only. */
    fun isLocked(p: PageEntity): Boolean = !unlocked && isPrivate(p)

    fun isLocked(nb: NotebookEntity): Boolean = !unlocked && (nb.isPrivate || active.isPrivate)

    /** A private constellation while locked: code and name only, and loading it asks for the password. */
    fun isLocked(c: Constellation): Boolean = !unlocked && c.isPrivate

    /** Called on any touch or key press: postpones idle auto-lock. */
    fun touch() { lastActivity = Platform.nowMillis(); idleSynced = false }

    /** Last pen, touch, mouse-button or key input (mouse movement alone doesn't count). */
    private var lastInput = 0L

    /** Input that should hold off a sync: [pressed] is false for a mouse moving or a pen hovering. */
    fun touch(pressed: Boolean) {
        touch()
        if (pressed) lastInput = Platform.nowMillis()
    }

    /** Set once the idle full sync has run, until the next input. */
    private var idleSynced = false

    /** Phones and tablets: the full sync of every constellation, 3 minutes after leaving the app. */
    private var leaveSyncJob: Job? = null

    fun onBackground() {
        backgroundedAt = Platform.nowMillis()
        foreground = false
        scope.launch { flushAll(); syncNow() }
        leaveSyncJob?.cancel()
        leaveSyncJob = scope.launch { delay(180_000); syncNow(all = true) }
    }

    fun onForeground() {
        foreground = true
        updates.onForeground()
        leaveSyncJob?.cancel()
        leaveSyncJob = null
        if (backgroundedAt != null) syncNow()
        val at = backgroundedAt ?: return
        backgroundedAt = null
        val s = prefs.lock ?: return
        if (unlocked && s.lockOnLeave && Platform.nowMillis() - at > 30_000) lock()
        touch()
    }

    /**
     * Runs [action] now if [needed] is false or the key is unlocked. Otherwise asks for the
     * master password (or asks to set one first) and runs it after.
     */
    fun withUnlock(needed: Boolean = true, action: () -> Unit) {
        if (!needed || unlocked) { action(); return }
        lockDialog = LockDialogRequest(if (hasPassword) LockMode.Unlock else LockMode.Set, action)
    }

    /** Creates the master password. Generates the master key and unlocks. */
    suspend fun setMasterPassword(password: String) {
        val salt = Crypto.random(16)
        val iterations = KDF_ITERATIONS
        val d = withContext(Dispatchers.Default) { Kdf.pbkdf2(password.encodeToByteArray(), salt, iterations, 32) }
        val k = Crypto.random(32)
        val wrapped = if (Crypto.available) Kdf.hex(Crypto.seal(d, k)) else ""
        updatePrefs {
            it.copy(lock = LockSettings(
                salt = Kdf.hex(salt), iterations = iterations, verifier = Sha256.hex(d), wrappedKey = wrapped,
                keyId = keyIdOf(k), changedAt = Platform.nowMillis(),
            ))
        }
        masterKey = k
        unlocked = true
        resolveForeign()
        touch()
    }

    /** Checks the password; returns the master key or null. */
    private suspend fun keyFor(password: String): ByteArray? {
        val s = prefs.lock ?: return null
        val d = withContext(Dispatchers.Default) {
            Kdf.pbkdf2(password.encodeToByteArray(), Kdf.unhex(s.salt), s.iterations, 32)
        }
        if (Sha256.hex(d) != s.verifier) return null
        if (!Crypto.available || s.wrappedKey.isEmpty()) return ByteArray(32)
        return Crypto.open(d, Kdf.unhex(s.wrappedKey))
    }

    suspend fun unlockWithPassword(password: String): Boolean {
        val k = keyFor(password) ?: return false
        unlockWith(k)
        return true
    }

    suspend fun unlockWithBiometrics(): Boolean {
        val blob = prefs.lock?.bioBlob ?: return false
        val k = Biometrics.unlock(blob) ?: return false
        unlockWith(if (k.isEmpty()) ByteArray(32) else k)
        return true
    }

    private fun unlockWith(k: ByteArray) {
        masterKey = k
        // Settings from before sync have no key id yet.
        prefs.lock?.let { s -> if (s.keyId.isEmpty()) updatePrefs { it.copy(lock = s.copy(keyId = keyIdOf(k))) } }
        unlocked = true
        resolveForeign()
        touch()
        // Pages that were opened while locked load again.
        editors.entries.removeAll { it.value.locked }
        if (syncReady && syncStatus is SyncStatus.Error) syncNow()
        // Private pages can be recognised now.
        scope.launch { inkIndex.refresh(pages.value.filter { isPrivate(it) }) }
    }

    /** Re-wraps the same master key under a new password. Private files don't change. */
    suspend fun changePassword(old: String, new: String): Boolean {
        val k = keyFor(old) ?: return false
        val s = prefs.lock ?: return false
        val salt = Crypto.random(16)
        val d = withContext(Dispatchers.Default) { Kdf.pbkdf2(new.encodeToByteArray(), salt, KDF_ITERATIONS, 32) }
        val wrapped = if (Crypto.available) Kdf.hex(Crypto.seal(d, k)) else ""
        updatePrefs {
            it.copy(lock = s.copy(
                salt = Kdf.hex(salt), iterations = KDF_ITERATIONS, verifier = Sha256.hex(d), wrappedKey = wrapped,
                keyId = keyIdOf(k), changedAt = Platform.nowMillis(),
            ))
        }
        masterKey = k
        unlocked = true
        resolveForeign()
        return true
    }

    /** Turns fingerprint / face / device PIN unlock on (asks the user to authenticate) or off. */
    suspend fun setBiometrics(on: Boolean): Boolean {
        val s = prefs.lock ?: return false
        if (!on) {
            Biometrics.forget()
            updatePrefs { it.copy(lock = s.copy(bioBlob = null)) }
            return true
        }
        val k = masterKey ?: return false
        val blob = Biometrics.enrol(k) ?: return false
        updatePrefs { it.copy(lock = s.copy(bioBlob = blob)) }
        return true
    }

    fun setLockOptions(autoLockMinutes: Int, lockOnLeave: Boolean) {
        val s = prefs.lock ?: return
        updatePrefs { it.copy(lock = s.copy(autoLockMinutes = autoLockMinutes, lockOnLeave = lockOnLeave)) }
    }

    /** Saves open private pages, then forgets the key. Their tabs stay, showing a lock. */
    fun lock() {
        if (!unlocked) return
        scope.launch {
            val privateIds = pages.value.filter { isPrivate(it) }.map { it.id }.toSet()
            val eds = editors.filterKeys { it in privateIds }
            eds.values.forEach { it.endTextEdit(); it.flush() }
            eds.keys.forEach { editors.remove(it) }
            masterKey?.fill(0)
            masterKey = null
            unlocked = false
            resolveForeign()
            // Leave a private notebook's map scene, and a private constellation (for one that isn't).
            val scene = mapScene
            if (scene != null && notebooks.value.firstOrNull { it.id == scene }?.isPrivate == true) enterNotebook(null)
            if (active.isPrivate) {
                val to = loadedIds.mapNotNull { constellation(it) }.lastOrNull { !it.isPrivate }?.id ?: MAIN_CONSTELLATION
                switchConstellation(to)
            }
        }
    }

    private suspend fun convert(pageId: String, priv: Boolean) {
        // In a private constellation every page stays encrypted, whatever its own setting.
        val renamed = try { repo.convertPrivacy(pageId, priv || repo.allPrivate) } catch (_: Repository.LockedException) { false }
        // Its images got new names: an open editor would save the old ones back, so it reloads.
        if (renamed) { editors.remove(pageId)?.retire(); syncRevision++ }
    }

    /** Marks a page private or not, encrypting or decrypting its files. */
    fun setPagePrivate(pageId: String, on: Boolean) {
        val p = pages.value.firstOrNull { it.id == pageId } ?: return
        withUnlock {
            scope.launch {
                editors[pageId]?.let { it.endTextEdit(); it.flush() }
                val current = repo.page(pageId) ?: return@launch
                repo.updatePage(current.copy(isPrivate = on))
                convert(pageId, on || isPrivate(p.copy(isPrivate = false)))
            }
        }
    }

    /** Marks a notebook private or not, encrypting or decrypting every page in it. */
    fun setNotebookPrivate(notebookId: String, on: Boolean) {
        withUnlock {
            scope.launch {
                val nb = repo.notebook(notebookId) ?: return@launch
                val pgs = repo.pagesOfNotebook(notebookId)
                pgs.forEach { pg -> editors[pg.id]?.let { it.endTextEdit(); it.flush() } }
                repo.updateNotebook(nb.copy(isPrivate = on))
                pgs.forEach { convert(it.id, on || it.isPrivate) }
            }
        }
    }

    // ---- constellations: switching, loading, editing, moving ----

    private fun setRegistry(list: List<Constellation>) {
        val before = constellations
        constellations = list
        ConstellationStore.save(list)
        // Deleted on another device: leave it (back to Main), close it, and remove this device's copy.
        val gone = list.filter { c -> c.deleted && !c.isMain && before.any { it.id == c.id && !it.deleted } }
        if (gone.any { it.id == activeId }) {
            switchConstellation(MAIN_CONSTELLATION) { gone.forEach { finishDelete(it.id, it) } }
        } else gone.forEach { finishDelete(it.id, it) }
        for (id in repos.keys.toList()) if (constellation(id) == null && id != activeId) closeRepo(id)
        for ((id, r) in repos) constellation(id)?.let { r.allPrivate = it.isPrivate }
        resolveForeign()
    }

    private fun updateConstellation(id: String, change: (Constellation) -> Constellation) {
        setRegistry(constellations.map { if (it.id == id) change(it) else it })
    }

    /** Merges the registry with OneDrive's copy and uploads ours if it differs. */
    private suspend fun syncRegistry() {
        val root = drive.ensureRoot()
        val remoteBytes = drive.downloadPath(root.id, "constellations.json")
        val remote = remoteBytes?.let { ConstellationStore.decode(it) }
        val merged = if (remote == null) constellations else ConstellationStore.merge(constellations, remote)
        if (merged != constellations) withContext(Dispatchers.Main.immediate) { setRegistry(merged) }
        val shared = ConstellationStore.encodeShared(merged)
        if (remote == null || !shared.contentEquals(ConstellationStore.encodeShared(remote))) drive.upload(root.id, "constellations.json", shared)
    }

    /** Updates a constellation's notebook and page counts (shown in the picker while it's unloaded). */
    private suspend fun refreshCounts(id: String, r: Repository) {
        val nbs = r.allNotebooks().count { !it.deleted }
        val pgs = r.allPages().count { !it.deleted }
        val c = constellation(id) ?: return
        if (c.notebookCount != nbs || c.pageCount != pgs) {
            withContext(Dispatchers.Main.immediate) { updateConstellation(id) { it.copy(notebookCount = nbs, pageCount = pgs, countsAt = Platform.nowMillis()) } }
        }
    }

    private fun closeRepo(id: String) {
        val r = repos.remove(id) ?: return
        try { r.close() } catch (_: Exception) { }
    }

    /**
     * Shows constellation [id] on the map (loading it as a map tab if needed), then runs [then].
     * Its map returns to the scene and camera it was left at.
     */
    fun switchConstellation(id: String, then: (() -> Unit)? = null) {
        if (id == activeId) { then?.invoke(); return }
        val c = constellation(id) ?: return
        if (isLocked(c)) { withUnlock { switchConstellation(id, then) }; return }
        scope.launch {
            flushAll()
            val from = activeId
            // Remember where this constellation's map was, and its page titles for greyed tabs.
            val titles = pages.value.associate { it.id to it.title }
            map.switchConstellation(from, id)
            refreshCounts(from, repo)
            val r = openRepo(c)
            // Read the new library before showing it, so the map never lays out a mix of two.
            _notebooks.value = r.notebooks.first()
            _pages.value = r.pages.first()
            _groups.value = r.groups.first()
            _folders.value = r.folders.first()
            _links.value = r.links.first()
            activeId = id
            repo = r
            attach(r)
            inkText = emptyMap()
            inkIndex = newInkIndex(r)
            inkIndex.setModelReady(inkModelReady)
            updatePrefs { p ->
                val scenes = p.constellationScenes + (from to (p.openNotebookId ?: ""))
                val here = p.tabs.filter { t -> p.tabOwners[t] == id || (p.tabOwners[t] == null && id == MAIN_CONSTELLATION) }
                p.copy(
                    activeConstellation = id,
                    loadedConstellations = if (id in p.loadedConstellations) p.loadedConstellations else p.loadedConstellations + id,
                    constellationScenes = scenes,
                    openNotebookId = scenes[id]?.ifEmpty { null }?.takeIf { nb -> _notebooks.value.any { it.id == nb && !it.deleted } },
                    newPagesNotebookId = null,
                    activePageId = p.activePageId?.takeIf { it in here } ?: here.lastOrNull(),
                    tabTitles = p.tabTitles + titles.filterKeys { it in p.tabs },
                )
            }
            updateConstellation(id) { it.copy(lastOpened = Platform.nowMillis()) }
            // First time here on this device (made elsewhere): fetch it now rather than at the next round.
            if (_pages.value.isEmpty() && _notebooks.value.isEmpty() && (c.pageCount > 0 || c.notebookCount > 0)) syncNow()
            inkIndex.refresh(r.allPages())
            then?.invoke()
        }
    }

    /** The prompt's Yes: loads the constellation and opens the page. */
    fun confirmConstellationPrompt() {
        val (cid, pageId) = constellationPrompt ?: return
        constellationPrompt = null
        switchConstellation(cid) { openPage(pageId) }
    }

    /** Closes a map tab: saves and closes that constellation's library. Its page tabs stay, greyed. */
    fun unloadConstellation(id: String) {
        val others = loadedIds.filter { it != id }
        if (others.isEmpty()) return
        scope.launch {
            if (id == activeId) {
                switchConstellation(others.last()) { finishUnload(id) }
            } else finishUnload(id)
        }
    }

    private fun finishUnload(id: String) {
        scope.launch {
            val pageIds = prefs.tabOwners.filterValues { it == id }.keys
            pageIds.forEach { pid -> editors.remove(pid)?.let { it.endTextEdit(); it.flush() } }
            repos[id]?.let { refreshCounts(id, it) }
            closeRepo(id)
            map.forgetConstellation(id)
            updatePrefs { it.copy(loadedConstellations = it.loadedConstellations - id) }
        }
    }

    /** Makes a new, empty constellation and switches to it. [code] must be free and valid. */
    fun createConstellation(name: String, code: String, private: Boolean = false) = withUnlock(needed = private) {
        val now = Platform.nowMillis()
        val c = Constellation(app.signotes.model.newId(), code, name.ifBlank { "Constellation" }, createdAt = now, updatedAt = now, isPrivate = private, lastOpened = now)
        setRegistry(constellations + c)
        switchConstellation(c.id)
        requestSync()
    }

    fun renameConstellation(id: String, name: String, code: String) {
        updateConstellation(id) { it.copy(name = name.ifBlank { it.name }, code = code, updatedAt = Platform.nowMillis()) }
        requestSync()
    }

    /** Codes in use by other constellations (for the edit dialog). */
    fun constellationCodes(except: String? = null): Set<String> =
        constellations.filter { !it.deleted && it.id != except }.map { it.code }.toSet()

    /**
     * Deletes a constellation (never Main): its notebooks and pages are removed from every device.
     * This device's files are removed; OneDrive's folder stays until cleaned up by hand.
     */
    fun deleteConstellation(id: String) {
        val c = constellation(id) ?: return
        if (c.isMain) return
        if (id == activeId) switchConstellation(MAIN_CONSTELLATION) { finishDelete(id) } else finishDelete(id)
    }

    private fun finishDelete(id: String, known: Constellation? = null) {
        prefs.tabOwners.filterValues { it == id }.keys.forEach { pid -> editors.remove(pid)?.retire() }
        closeRepo(id)
        map.forgetConstellation(id)
        updatePrefs { p ->
            val gone = p.tabOwners.filterValues { it == id }.keys
            p.copy(
                loadedConstellations = p.loadedConstellations - id,
                tabs = p.tabs - gone, tabOwners = p.tabOwners - gone, tabTitles = p.tabTitles - gone,
                constellationScenes = p.constellationScenes - id,
            )
        }
        val c = known ?: constellation(id) ?: return
        if (!c.deleted) updateConstellation(id) { it.copy(deleted = true, updatedAt = Platform.nowMillis()) }
        // This device's copy goes; the tombstone in the registry removes it from the others.
        scope.launch(Dispatchers.Default) { deleteTree(c.localRoot) }
        requestSync()
    }

    private fun deleteTree(path: String) {
        for (name in Platform.listDir(path)) {
            val child = "$path/$name"
            if (Platform.listDir(child).isNotEmpty()) deleteTree(child)
            Platform.deleteFile(child)
        }
        Platform.deleteFile(path)
    }

    /**
     * Moves a notebook (with its pages and groups) or a loose page from the active constellation to
     * [targetId]. Private pages need the key (their images are listed inside encrypted files).
     */
    fun moveToConstellation(targetId: String, notebookId: String? = null, pageId: String? = null) {
        val target = constellation(targetId) ?: return
        val src = repo
        val involvesPrivate = when {
            notebookId != null -> notebooks.value.firstOrNull { it.id == notebookId }?.isPrivate == true ||
                pages.value.any { it.notebookId == notebookId && it.isPrivate }
            else -> pages.value.firstOrNull { it.id == pageId }?.let { isPrivate(it) } == true
        } || active.isPrivate || target.isPrivate
        withUnlock(needed = involvesPrivate && Crypto.available) {
            scope.launch {
                val ids = if (notebookId != null) pages.value.filter { it.notebookId == notebookId }.map { it.id }.toSet() else setOfNotNull(pageId)
                ids.forEach { id -> editors.remove(id)?.let { it.endTextEdit(); it.flush() } }
                val open = repos[target.id]
                val dst = open ?: openLibrary(target)
                try {
                    val r = if (notebookId != null) app.signotes.data.Transfer.moveNotebook(src, dst, notebookId)
                    else app.signotes.data.Transfer.movePage(src, dst, pageId ?: return@launch)
                    if (r != null) {
                        refreshCounts(target.id, dst)
                        refreshCounts(activeId, src)
                        if (notebookId != null && prefs.openNotebookId == notebookId) enterNotebook(null)
                        updatePrefs { p -> p.copy(tabOwners = p.tabOwners + ids.filter { it in p.tabs }.associateWith { target.id }) }
                        constellationMessage = buildString {
                            append("Moved ${r.pages} page${if (r.pages == 1) "" else "s"} to ${target.code} · ${target.name}.")
                            r.newCode?.let { append(" The notebook's ID was taken there, so it is now $it.") }
                        }
                    }
                } catch (_: Repository.LockedException) {
                    constellationMessage = "Unlock private pages first: they can't be moved while locked."
                } finally {
                    if (open == null) dst.close()
                }
                requestSync()
            }
        }
    }

    // ---- links into other constellations ----

    /** A linked page that lives in another constellation: shown as a ghost tile labelled with its code. */
    data class ForeignPage(
        val pageId: String,
        val constellationId: String,
        /** The other constellation's code, e.g. WORK. */
        val code: String,
        /** Its page ID there, e.g. CW-2612050003 (empty while that constellation is private and locked). */
        val displayId: String,
        /** Its title (empty while that constellation is private and locked). */
        val title: String,
        val locked: Boolean,
    ) {
        /** WORK·CW-2612050003, or just WORK while locked. */
        val label: String get() = if (displayId.isBlank()) code else "$code·$displayId"
    }

    /** Pages linked from here that live in another constellation, by page id. */
    var foreignPages by mutableStateOf<Map<String, ForeignPage>>(emptyMap())
        private set

    private var foreignJob: Job? = null
    private var foreignKey = ""

    /** Finds which constellation each unresolved link end lives in (opening the others briefly). */
    private fun resolveForeign() {
        sealOldImages()
        foreignJob?.cancel()
        foreignJob = scope.launch {
            delay(300) // let a constellation switch settle
            val here = pages.value.map { it.id }.toSet()
            val missing = links.value.flatMap { listOf(it.pageA, it.pageB) }.filter { it !in here }.toSet()
            val others = constellations.filter { !it.deleted && it.id != activeId }
            val key = activeId + "|" + missing.sorted().joinToString(",") + "|" +
                others.joinToString(",") { "${it.id}:${it.code}:${it.countsAt}:${isLocked(it)}" }
            if (key == foreignKey) return@launch
            if (missing.isEmpty()) { foreignPages = emptyMap(); foreignKey = key; return@launch }
            val found = HashMap<String, ForeignPage>()
            for (c in others) {
                val left = missing - found.keys
                if (left.isEmpty()) break
                try {
                    withLibrary(c) { r ->
                        val all = r.allPages().filter { !it.deleted }
                        val hits = all.filter { it.id in left }
                        if (hits.isEmpty()) return@withLibrary
                        val locked = isLocked(c)
                        val ids = if (locked) emptyMap() else app.signotes.model.PageIds.compute(all, r.allNotebooks().filter { !it.deleted })
                        for (p in hits) found[p.id] = ForeignPage(p.id, c.id, c.code, ids[p.id] ?: "", if (locked) "" else p.title, locked)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // a library that can't be opened right now: its links stay hidden this round
                }
            }
            foreignPages = found
            foreignKey = key
        }
    }

    private var sealJob: Job? = null

    /**
     * Once per constellation and device, after unlock: images in private pages from before 1.5.0 were
     * stored plain; this encrypts them (new names, plain copies removed, which sync passes on).
     */
    private fun sealOldImages() {
        if (!unlocked || !Crypto.available || sealJob?.isActive == true) return
        val id = activeId
        if (id in prefs.imagesSealed) return
        val r = repo
        sealJob = scope.launch {
            delay(1500)
            var changed = false
            try {
                for (p in r.allPages()) {
                    if (p.deleted || !r.effectivelyPrivate(p)) continue
                    if (r.convertPrivacy(p.id, true)) { changed = true; editors.remove(p.id)?.retire() }
                }
            } catch (_: Repository.LockedException) {
                return@launch // locked again part-way: try next time
            }
            if (id == activeId && changed) syncRevision++
            updatePrefs { it.copy(imagesSealed = (it.imagesSealed + id).distinct()) }
            if (changed) requestSync()
        }
    }

    // ---- private constellations ----

    /**
     * Makes constellation [id] private (every page encrypted) or not (pages go back to their own and
     * their notebook's setting). Needs the master password; rewrites the files in one pass, then syncs.
     */
    fun setConstellationPrivate(id: String, on: Boolean) {
        val c = constellation(id) ?: return
        if (c.isPrivate == on) return
        withUnlock(needed = Crypto.available) {
            scope.launch {
                if (id == activeId) flushAll()
                busyMessage = if (on) "Encrypting ${c.code}…" else "Decrypting ${c.code}…"
                try {
                    updateConstellation(id) { it.copy(isPrivate = on, updatedAt = Platform.nowMillis()) }
                    val now = constellation(id) ?: return@launch
                    withLibrary(now) { r -> r.allPrivate = on; r.convertAll() }
                    if (id == activeId) { editors.values.forEach { it.retire() }; editors.clear(); syncRevision++ }
                    constellationMessage = if (on) "${c.code} is private: its pages are encrypted, and it needs the master password to open."
                    else "${c.code} is no longer private. Notebooks and pages marked private themselves stay private."
                } catch (_: Repository.LockedException) {
                    constellationMessage = "Unlock private pages first."
                } finally { busyMessage = null }
                requestSync()
            }
        }
    }

    /** How many notebooks and pages inside are marked private themselves: (notebooks, pages). */
    suspend fun privateInside(constellationId: String, notebookId: String? = null): Pair<Int, Int> {
        val c = constellation(constellationId) ?: return 0 to 0
        return withLibrary(c) { r ->
            if (notebookId != null) {
                val nb = r.notebook(notebookId)
                (if (nb?.isPrivate == true) 1 else 0) to r.pagesOfNotebook(notebookId).count { !it.deleted && it.isPrivate }
            } else r.allNotebooks().count { !it.deleted && it.isPrivate } to r.allPages().count { !it.deleted && it.isPrivate }
        }
    }

    /**
     * Clears the private setting of every notebook and page inside constellation [constellationId]
     * (or only inside [notebookId]) and decrypts their files, unless the constellation itself is private.
     */
    fun clearPrivateInside(constellationId: String, notebookId: String? = null) {
        val c = constellation(constellationId) ?: return
        withUnlock(needed = Crypto.available) {
            scope.launch {
                if (c.id == activeId) flushAll()
                busyMessage = "Updating private settings…"
                try {
                    val n = withLibrary(c) { r ->
                        var count = 0
                        val nbs = r.allNotebooks().filter { !it.deleted && it.isPrivate && (notebookId == null || it.id == notebookId) }
                        nbs.forEach { r.updateNotebook(it.copy(isPrivate = false)); count++ }
                        val pgs = r.allPages().filter { !it.deleted && it.isPrivate && (notebookId == null || it.notebookId == notebookId) }
                        pgs.forEach { r.updatePage(it.copy(isPrivate = false)); count++ }
                        val touched = r.allPages().filter { !it.deleted && (notebookId == null || it.notebookId == notebookId) }
                        for (p in touched) r.convertPrivacy(p.id, r.effectivelyPrivate(p))
                        count
                    }
                    if (c.id == activeId) { editors.values.forEach { it.retire() }; editors.clear(); syncRevision++ }
                    constellationMessage = if (n == 0) "Nothing inside was marked private." else "Cleared the private setting of $n item${if (n == 1) "" else "s"}." +
                        if (c.isPrivate) " The constellation itself is still private, so its pages stay encrypted." else ""
                } catch (_: Repository.LockedException) {
                    constellationMessage = "Unlock private pages first."
                } finally { busyMessage = null }
                requestSync()
            }
        }
    }

    /** Asks to confirm "Clear private settings inside…": (constellation id, notebook id or null for all of it). */
    var clearPrivateRequest by mutableStateOf<Pair<String, String?>?>(null)

    /** A long job in progress (encrypting a constellation, …), shown over the app. */
    var busyMessage by mutableStateOf<String?>(null)

    /** Saves map positions without marking anything as edited. */
    fun saveMapPositions(notebooks: Map<String, Pair<Float, Float>>, pages: Map<String, Pair<Float, Float>>) {
        val r = repo // the library on screen now (a constellation switch saves the old one's positions first)
        scope.launch {
            notebooks.forEach { (id, p) -> r.setNotebookPos(id, p.first, p.second) }
            pages.forEach { (id, p) -> r.setPagePos(id, p.first, p.second) }
        }
    }
}

/** Sync waits for this long without input or edits (milestone 12 polish: not between strokes). */
private const val SYNC_IDLE_MS = 10_000L
