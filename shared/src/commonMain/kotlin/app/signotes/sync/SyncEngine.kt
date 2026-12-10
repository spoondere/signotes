package app.signotes.sync

import app.signotes.data.FolderEntity
import app.signotes.data.GroupEntity
import app.signotes.data.InkCodec
import app.signotes.data.LinkEntity
import app.signotes.data.LockSettings
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.data.Repository
import app.signotes.data.Sha256
import app.signotes.export.LibraryFile
import app.signotes.model.PageObjects
import app.signotes.model.suggestCode
import app.signotes.platform.Platform
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What one sync did. */
class SyncReport(
    val uploaded: Int, val downloaded: Int, val merged: Int, val deleted: Int,
    /** Files of private pages that wait for the master password. */
    val waiting: Int,
    /** Pages whose content changed here because of the sync (open ones reload). */
    val changedPages: Set<String>,
)

/** The master password's public half, shared between devices through keys.json. */
@Serializable
class KeysFile(val salt: String, val iterations: Int, val verifier: String, val wrappedKey: String, val keyId: String, val changedAt: Long)

/** This device and OneDrive use different master passwords; sync waits until they're joined. */
class KeyConflict(val remote: KeysFile) : Exception("Your other device uses a different master password.")

/** This device's master key hasn't been identified yet (set before sync existed): unlock once. */
class KeyUnknown : Exception("Unlock private pages once so sync can check your master password.")

/** What sync needs from the app beyond the repository. */
interface SyncHost {
    val lock: LockSettings?
    /** Adopts master password settings from another device (this device had none). */
    fun adoptLock(k: KeysFile)
    /** Whether a page has unsaved edits open right now (its files are left for the next round). */
    fun busy(pageId: String): Boolean
    fun progress(text: String)
}

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * Two-way sync between this device's files and /Signotes in OneDrive.
 *
 * Remote layout (the same as the Signotes export file):
 *   library.json, keys.json, pages/<id>/page.json, pages/<id>/chunk-NNN.ink, pages/<id>/objects.json, assets/<name>
 *
 * Each file is compared three ways: as it is here (content hash), as it is in OneDrive (version tag),
 * and as it was when both last agreed. Only changed files move. When both sides changed:
 * - library.json and page.json merge record by record, the newer edit winning;
 * - ink bands merge stroke by stroke (strokes are never lost, an erase on one side may come back);
 * - objects.json merges text boxes and images by id.
 * Private pages' files travel encrypted; merging them needs the master password.
 */
class SyncEngine(
    private val repo: Repository, private val drive: OneDrive, private val store: SyncStore, private val host: SyncHost,
    /** The constellation's folder under /Signotes; empty = Main, which is the Signotes folder itself. */
    private val remoteDir: List<String> = emptyList(),
) {
    /** Main also carries keys.json, and must skip the other constellations' folder inside it. */
    private val isMain = remoteDir.isEmpty()

    private class LocalFile(val hash: String, val read: suspend () -> ByteArray?)

    private var up = 0
    private var down = 0
    private var merged = 0
    private var deleted = 0
    private var waiting = 0
    private val changed = HashSet<String>()

    suspend fun run(): SyncReport {
        up = 0; down = 0; merged = 0; deleted = 0; waiting = 0; changed.clear()
        var st = store.loadState()

        // 1. The Signotes folder.
        host.progress("Connecting…")
        val root = drive.ensureFolder(remoteDir)
        if (st.rootId != root.id) st = SyncState(rootId = root.id)
        val rootId = root.id

        // 2. What changed in OneDrive since last time.
        host.progress("Checking OneDrive…")
        st = pullDelta(st, rootId)
        store.saveState(st)
        // Main lives in the Signotes folder itself: leave out the other constellations and the registry.
        val remote = remoteFiles(st, rootId).filterKeys { !(isMain && (it.startsWith("constellations/") || it == "constellations.json")) }

        // 3. Master password settings (one set for every constellation, kept beside Main).
        if (isMain) syncKeys(st, rootId, remote)

        // 4. Structure first: library.json, then each page.json.
        host.progress("Updating notebooks…")
        remote["library.json"]?.let { (id, tag) ->
            if (st.synced["library.json"]?.tag != tag) {
                val bytes = drive.download(id); down++
                mergeLibrary(json.decodeFromString(LibraryFile.serializer(), bytes.decodeToString()))
                st.synced["library.json"] = Synced(Sha256.hex(bytes), tag)
            }
        }
        val pageJsons = remote.filterKeys { it.endsWith("/page.json") }
        var n = 0
        limited(pageJsons.entries.filter { (path, v) -> st.synced[path]?.tag != v.second }) { (path, v) ->
            val bytes = drive.download(v.first); down++
            val p = try { json.decodeFromString(PageEntity.serializer(), bytes.decodeToString()) } catch (_: Exception) { null }
            if (p != null) mergePage(p)
            st.synced[path] = Synced(Sha256.hex(bytes), v.second)
            if (++n % 50 == 0) { host.progress("Updating pages… $n"); store.saveState(st) }
        }
        store.saveState(st)

        // 5. Content: ink bands, text and images, assets.
        val local = localFiles()
        val contentPaths = (local.keys + remote.keys).filter { it.startsWith("pages/") && !it.endsWith("/page.json") }.toSet()
        val todo = contentPaths.filter { path ->
            val s = st.synced[path]
            val l = local[path]?.hash
            val r = remote[path]?.second
            !(s != null && l == s.hash && r == s.tag)
        }
        n = 0
        limited(todo) { path ->
            reconcileContent(st, rootId, path, local[path], remote[path])
            if (++n % 25 == 0) { host.progress("Syncing pages… $n of ${todo.size}"); store.saveState(st) }
        }
        store.saveState(st)

        // Assets never change once written (named by their contents): copy whatever is missing on one
        // side, unless it was there before and has been removed (an image that became private is
        // stored again, encrypted, and its plain copy removed): then remove it on the other side too.
        val localAssets = repo.assetNames().toSet()
        val remoteAssets = remote.keys.filter { it.startsWith("assets/") }.map { it.removePrefix("assets/") }.toSet()
        val remoteOnly = (remoteAssets - localAssets).toList()
        val localOnly = (localAssets - remoteAssets).toList()
        limited(remoteOnly) { name ->
            val (id, tag) = remote.getValue("assets/$name")
            if (st.synced.containsKey("assets/$name")) {
                // removed here since the last sync
                drive.delete(id); st.items.remove(id); st.synced.remove("assets/$name"); deleted++
            } else {
                repo.importAsset(name, drive.download(id)); down++
                st.synced["assets/$name"] = Synced(name, tag)
            }
        }
        // Removed in OneDrive: remove here too, but only if no page here uses it (otherwise send it back).
        val gone = localOnly.filter { st.synced.containsKey("assets/$it") }
        val inUse = if (gone.isEmpty()) emptySet() else repo.assetsInUse()
        limited(localOnly) { name ->
            if (name in gone && inUse != null && name !in inUse) {
                repo.deleteAsset(name); st.synced.remove("assets/$name"); deleted++
                return@limited
            }
            val bytes = repo.readRaw("assets/$name") ?: return@limited
            host.progress("Uploading images…")
            val item = drive.upload(rootId, "assets/$name", bytes); up++
            record(st, item, "assets/$name", name)
        }

        // 6. Push structure that's newer here (after the merges above).
        host.progress("Saving to OneDrive…")
        val fresh = structureFiles()
        limited(fresh.entries.filter { (path, f) -> st.synced[path]?.hash != f.hash }) { (path, f) ->
            val bytes = f.read() ?: return@limited
            val item = drive.upload(rootId, path, bytes); up++
            record(st, item, path, f.hash)
        }
        st = st.copy(lastSync = Platform.nowMillis())
        store.saveState(st)
        return SyncReport(up, down, merged, deleted, waiting, changed.toSet())
    }

    /** Runs [block] over [items], four at a time (network calls overlap; state stays on one thread). */
    private suspend fun <T> limited(items: Collection<T>, block: suspend (T) -> Unit) {
        if (items.isEmpty()) return
        val sem = Semaphore(4)
        coroutineScope { items.map { async { sem.withPermit { block(it) } } }.awaitAll() }
    }

    private fun record(st: SyncState, item: DriveItem, path: String, hash: String) {
        st.items[item.id] = RemoteItem(item.name, item.parentId, false, item.tag)
        st.synced[path] = Synced(hash, item.tag ?: "")
    }

    // ------------------------------------------------------------------ remote listing

    private suspend fun pullDelta(start: SyncState, rootId: String): SyncState {
        var st = start
        var link = st.deltaLink
        var wholeDrive = st.wholeDrive
        while (true) {
            val page = try {
                drive.delta(link, rootId, wholeDrive)
            } catch (e: GraphError) {
                when {
                    e.status == 410 -> { st = st.copy(deltaLink = null, items = HashMap()); link = null; continue }
                    // Work or school OneDrive can't list changes in a single folder: list the whole drive instead.
                    link == null && !wholeDrive && e.status in 400..499 -> { wholeDrive = true; continue }
                    else -> throw e
                }
            }
            for (it in page.items) {
                if (it.deleted) { st.items.remove(it.id); continue }
                // Listing the whole drive: keep only what lies inside /Signotes.
                if (wholeDrive && it.id != rootId && it.parentId != rootId && !st.items.containsKey(it.parentId ?: "")) continue
                st.items[it.id] = RemoteItem(it.name, it.parentId, it.folder, it.tag)
            }
            if (page.next != null) { link = page.next; continue }
            return st.copy(deltaLink = page.deltaLink, wholeDrive = wholeDrive)
        }
    }

    /** Files under /Signotes: relative path → (item id, version tag). */
    private fun remoteFiles(st: SyncState, rootId: String): Map<String, Pair<String, String>> {
        val cache = HashMap<String, String?>()
        fun pathOf(id: String, depth: Int = 0): String? {
            if (id == rootId) return ""
            if (depth > 12) return null
            cache[id]?.let { return it }
            val it = st.items[id] ?: return null
            val parent = it.parent ?: return null
            val pp = pathOf(parent, depth + 1) ?: return null
            val p = if (pp.isEmpty()) it.name else "$pp/${it.name}"
            cache[id] = p
            return p
        }
        val out = HashMap<String, Pair<String, String>>()
        for ((id, it) in st.items) if (!it.folder && id != rootId) {
            val p = pathOf(id) ?: continue
            out[p] = id to (it.tag ?: "")
        }
        return out
    }

    // ------------------------------------------------------------------ local listing

    private fun canonical(lib: LibraryFile) = LibraryFile(
        lib.folders.sortedBy { it.id }, lib.notebooks.sortedBy { it.id },
        lib.groups.sortedBy { it.id }, lib.links.sortedWith(compareBy({ it.pageA }, { it.pageB })),
    )

    /** library.json and every page.json, generated from the database. */
    private suspend fun structureFiles(): Map<String, LocalFile> {
        val out = HashMap<String, LocalFile>()
        val lib = json.encodeToString(LibraryFile.serializer(), canonical(LibraryFile(repo.allFolders(), repo.allNotebooks(), repo.allGroups(), repo.allLinks()))).encodeToByteArray()
        out["library.json"] = LocalFile(Sha256.hex(lib)) { lib }
        for (p in repo.allPages()) {
            val b = json.encodeToString(PageEntity.serializer(), p).encodeToByteArray()
            out["pages/${p.id}/page.json"] = LocalFile(Sha256.hex(b)) { b }
        }
        return out
    }

    /** Ink bands and objects files, exactly as stored. */
    private suspend fun localFiles(): Map<String, LocalFile> {
        val out = HashMap<String, LocalFile>()
        for (c in repo.allChunks()) {
            val path = "pages/${c.pageId}/chunk-${c.idx.toString().padStart(3, '0')}.ink"
            out[path] = LocalFile(c.hash) { repo.readRaw(c.filePath) }
        }
        for (p in repo.allPages()) for (name in listOf("objects.json", "inktext.json")) {
            val rel = "pages/${p.id}/$name"
            val b = repo.readRaw(rel) ?: continue
            out[rel] = LocalFile(Sha256.hex(b)) { repo.readRaw(rel) }
        }
        return out
    }

    // ------------------------------------------------------------------ structure merges

    private suspend fun mergeLibrary(remote: LibraryFile) {
        for (f in remote.folders) {
            val ex = repo.folder(f.id)
            if (ex == null || f.updatedAt > ex.updatedAt) repo.importFolder(f)
        }
        val codes = repo.allNotebooks().filter { !it.deleted }.associate { it.code to it.id }.toMutableMap()
        for (nb in remote.notebooks) {
            val ex = repo.notebook(nb.id)
            if (ex != null && nb.updatedAt <= ex.updatedAt) continue
            var n = nb.copy(mapX = ex?.mapX ?: nb.mapX, mapY = ex?.mapY ?: nb.mapY)
            val owner = codes[n.code]
            if (!n.deleted && owner != null && owner != n.id) {
                // Two devices made notebooks with the same ID: this one gets a new code, which syncs back.
                n = n.copy(code = suggestCode(n.name, codes.keys), updatedAt = Platform.nowMillis())
            }
            ex?.let { codes.remove(it.code) }
            if (!n.deleted) codes[n.code] = n.id
            repo.importNotebook(n)
        }
        for (g in remote.groups) {
            val ex = repo.group(g.id)
            if (ex == null || g.updatedAt > ex.updatedAt) repo.importGroup(g)
        }
        val links = repo.allLinks().associateBy { it.pageA to it.pageB }
        for (l in remote.links) {
            val ex = links[l.pageA to l.pageB]
            if (ex == null || l.createdAt > ex.createdAt) repo.importLink(l)
        }
    }

    private suspend fun mergePage(p: PageEntity) {
        val ex = repo.page(p.id)
        if (ex != null && p.updatedAt <= ex.updatedAt) return
        // Keep this device's own map position: positions don't count as edits.
        repo.upsertPageRaw(p.copy(mapX = ex?.mapX ?: p.mapX, mapY = ex?.mapY ?: p.mapY))
    }

    // ------------------------------------------------------------------ content

    private suspend fun reconcileContent(st: SyncState, rootId: String, path: String, l: LocalFile?, r: Pair<String, String>?) {
        val pageId = path.removePrefix("pages/").substringBefore('/')
        val name = path.substringAfterLast('/')
        if (host.busy(pageId)) return
        val s = st.synced[path]
        val localChanged = l?.hash != s?.hash
        val remoteChanged = r?.second != s?.tag
        when {
            // only here
            r == null && l != null -> {
                if (s != null && !localChanged) {
                    // deleted in OneDrive, unchanged here: delete here
                    deleteLocal(pageId, name); st.synced.remove(path); deleted++; changed += pageId
                } else push(st, rootId, path, l)
            }
            // only in OneDrive
            l == null && r != null -> {
                if (s != null && !remoteChanged) {
                    drive.delete(r.first); st.items.remove(r.first); st.synced.remove(path); deleted++
                } else pull(st, path, r, pageId, name)
            }
            l == null || r == null -> st.synced.remove(path)
            !remoteChanged -> push(st, rootId, path, l)
            !localChanged -> pull(st, path, r, pageId, name)
            else -> merge(st, path, l, r, pageId, name)
        }
    }

    private suspend fun push(st: SyncState, rootId: String, path: String, l: LocalFile) {
        val bytes = l.read() ?: return
        val item = drive.upload(rootId, path, bytes); up++
        record(st, item, path, Sha256.hex(bytes))
    }

    private suspend fun pull(st: SyncState, path: String, r: Pair<String, String>, pageId: String, name: String) {
        val bytes = drive.download(r.first); down++
        writeLocal(pageId, name, bytes)
        st.synced[path] = Synced(Sha256.hex(bytes), r.second)
        changed += pageId
    }

    private suspend fun writeLocal(pageId: String, name: String, bytes: ByteArray) {
        when {
            name == "objects.json" -> repo.putObjectsRaw(pageId, bytes)
            name == "inktext.json" -> repo.putPageFileRaw(pageId, name, bytes)
            else -> chunkIndex(name)?.let { repo.putChunkRaw(pageId, it, bytes) }
        }
    }

    private suspend fun deleteLocal(pageId: String, name: String) {
        when {
            name == "objects.json" -> repo.putObjectsRaw(pageId, null)
            name == "inktext.json" -> repo.putPageFileRaw(pageId, name, null)
            else -> chunkIndex(name)?.let { repo.removeChunk(pageId, it) }
        }
    }

    private fun chunkIndex(name: String): Int? = name.removePrefix("chunk-").removeSuffix(".ink").toIntOrNull()

    /** Both sides changed. The merged result is written here and uploaded in the same round. */
    private suspend fun merge(st: SyncState, path: String, l: LocalFile, r: Pair<String, String>, pageId: String, name: String) {
        val remoteBytes = drive.download(r.first); down++
        val localBytes = l.read() ?: return pull(st, path, r, pageId, name)
        val remoteHash = Sha256.hex(remoteBytes)
        if (remoteHash == l.hash) { st.synced[path] = Synced(remoteHash, r.second); return }
        if (name == "inktext.json") {
            // A cache: keep this device's copy (it's redone from the merged ink anyway).
            st.synced[path] = Synced(remoteHash, r.second)
            val item = drive.upload(st.rootId ?: return, path, localBytes); up++
            record(st, item, path, l.hash)
            return
        }
        val lp: ByteArray; val rp: ByteArray
        try {
            lp = repo.open(localBytes); rp = repo.open(remoteBytes)
        } catch (_: Repository.LockedException) {
            waiting++; return
        }
        try {
            if (name == "objects.json") {
                val a = json.decodeFromString(PageObjects.serializer(), lp.decodeToString())
                val b = json.decodeFromString(PageObjects.serializer(), rp.decodeToString())
                val ids = a.texts.map { it.id }.toSet()
                val imgIds = a.images.map { it.id }.toSet()
                val out = PageObjects(texts = a.texts + b.texts.filter { it.id !in ids }, images = a.images + b.images.filter { it.id !in imgIds })
                repo.putObjectsPlain(pageId, json.encodeToString(PageObjects.serializer(), out).encodeToByteArray())
            } else {
                val idx = chunkIndex(name) ?: return
                val a = InkCodec.decode(lp)
                val ids = a.map { it.id }.toSet()
                val all = a + InkCodec.decode(rp).filter { it.id !in ids }
                repo.putChunkPlain(pageId, idx, InkCodec.encode(all))
            }
        } catch (_: Repository.LockedException) {
            waiting++; return
        } catch (_: Exception) {
            // One side can't be read: keep this device's copy and send it.
        }
        merged++
        changed += pageId
        // Remember OneDrive's version; the merged file here differs, so it is uploaded now.
        st.synced[path] = Synced(remoteHash, r.second)
        val rel = "pages/$pageId/$name"
        val now = repo.readRaw(rel) ?: return
        val item = drive.upload(st.rootId ?: return, path, now); up++
        record(st, item, path, Sha256.hex(now))
    }

    // ------------------------------------------------------------------ master password

    private suspend fun syncKeys(st: SyncState, rootId: String, remote: Map<String, Pair<String, String>>) {
        val mine = host.lock
        val r = remote["keys.json"]
        val theirs = r?.let { (id, _) ->
            try { json.decodeFromString(KeysFile.serializer(), drive.download(id).decodeToString()) } catch (_: Exception) { null }
        }
        if (mine != null && mine.keyId.isEmpty() && theirs != null) throw KeyUnknown()
        when {
            mine == null && theirs != null -> host.adoptLock(theirs)
            mine != null && (theirs == null || (theirs.keyId == mine.keyId && mine.changedAt > theirs.changedAt)) -> {
                if (mine.keyId.isEmpty()) return // not unlocked since sync arrived; try again later
                val k = KeysFile(mine.salt, mine.iterations, mine.verifier, mine.wrappedKey, mine.keyId, mine.changedAt)
                val bytes = json.encodeToString(KeysFile.serializer(), k).encodeToByteArray()
                val item = drive.upload(rootId, "keys.json", bytes); up++
                record(st, item, "keys.json", Sha256.hex(bytes))
            }
            mine != null && theirs != null && theirs.keyId == mine.keyId && theirs.changedAt > mine.changedAt -> host.adoptLock(theirs)
            mine != null && theirs != null && mine.keyId.isNotEmpty() && theirs.keyId != mine.keyId -> throw KeyConflict(theirs)
        }
    }
}
