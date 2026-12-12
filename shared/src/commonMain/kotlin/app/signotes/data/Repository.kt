package app.signotes.data

import app.signotes.model.BAND_H
import app.signotes.model.PageObjects
import app.signotes.model.Stroke
import app.signotes.model.newId
import app.signotes.platform.Crypto
import app.signotes.platform.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** Preset notebook colours, same as the prototype. */
val NOTEBOOK_COLOURS = listOf("#F15A24", "#F2992E", "#8DB34A", "#2E86C1", "#9E0B3E", "#CDB596", "#7C3AED", "#0A0A0A")

/**
 * The single entry point for stored data: Room for structure, chunk files for ink.
 * All writes go through here so sync (milestone 5) can hook in one place.
 */
class Repository(private val db: SignotesDb, private val root: String = Platform.dataDir()) {
    private val dao = db.dao()

    /** Closes the database (unloading a constellation). The repository can't be used after. */
    fun close() = db.close()

    /** The unlocked master key, or null while private pages are locked. Set by AppState. */
    var keyProvider: () -> ByteArray? = { null }

    class LockedException : Exception("Private page is locked")

    private val SEALED = byteArrayOf('S'.code.toByte(), 'G'.code.toByte(), 'N'.code.toByte(), 'E'.code.toByte())

    /** Name prefix of a private page's (encrypted) image. */
    private val PRIVATE_ASSET = "p-"
    private fun isSealed(b: ByteArray) = b.size >= 4 && b[0] == SEALED[0] && b[1] == SEALED[1] && b[2] == SEALED[2] && b[3] == SEALED[3]

    /** The whole constellation is private: every page in it is stored encrypted. Set when it's opened. */
    var allPrivate: Boolean = false

    /** A page is private if it is, its notebook is, or its constellation is. */
    suspend fun effectivelyPrivate(page: PageEntity): Boolean =
        allPrivate || page.isPrivate || (page.notebookId?.let { dao.notebook(it)?.isPrivate } ?: false)

    /** Re-writes every page's files to match its privacy now (after the constellation's flag changed). */
    suspend fun convertAll() {
        for (p in dao.allPages()) if (!p.deleted) convertPrivacy(p.id, effectivelyPrivate(p))
    }

    /** Encrypts file contents for private pages (where the platform supports it). */
    private fun seal(plain: ByteArray, priv: Boolean): ByteArray {
        if (!priv || !Crypto.available) return plain
        val key = keyProvider() ?: throw LockedException()
        return SEALED + Crypto.seal(key, plain)
    }

    /** Decrypts if the file is encrypted. */
    private fun unseal(bytes: ByteArray): ByteArray {
        if (!isSealed(bytes)) return bytes
        val key = keyProvider() ?: throw LockedException()
        return Crypto.open(key, bytes.copyOfRange(4, bytes.size)) ?: throw LockedException()
    }

    /**
     * Re-writes a page's ink bands and objects file encrypted ([priv] = true) or in the clear.
     * Called when a page or its notebook changes privacy, or the page moves notebook.
     */
    suspend fun convertPrivacy(pageId: String, priv: Boolean): Boolean = withContext(Dispatchers.IO) {
        // Images first (they change names in objects.json), then everything else.
        val renamed = remapAssets(pageId, priv)
        for (c in dao.chunks(pageId)) {
            val path = "$root/${c.filePath}"
            val bytes = Platform.readBytes(path) ?: continue
            if (isSealed(bytes) == (priv && Crypto.available)) continue
            val out = seal(unseal(bytes), priv)
            Platform.writeBytesAtomic(path, out)
            dao.upsertChunk(c.copy(hash = Sha256.hex(out), version = c.version + 1))
        }
        for (name in listOf("objects.json", "inktext.json")) {
            val f = "$root/pages/$pageId/$name"
            Platform.readBytes(f)?.let { bytes ->
                if (isSealed(bytes) != (priv && Crypto.available)) Platform.writeBytesAtomic(f, seal(unseal(bytes), priv))
            }
        }
        renamed
    }

    // ---- images of private pages (milestone 12) ----

    /**
     * Puts a page's images where its privacy says: a private page's images are encrypted files named
     * `p-<keyed fingerprint>.<ext>` (the name says nothing about the picture); other images are plain
     * files named by their SHA-256. Rewrites objects.json with the new names and removes copies no
     * page uses any more. True if any name changed (an open editor must reload the page).
     */
    private suspend fun remapAssets(pageId: String, priv: Boolean): Boolean {
        val f = "$root/pages/$pageId/objects.json"
        val raw = Platform.readBytes(f) ?: return false
        val obj = try {
            objJson.decodeFromString(PageObjects.serializer(), unseal(raw).decodeToString())
        } catch (e: LockedException) { throw e } catch (_: Exception) { return false }
        if (obj.images.isEmpty()) return false
        val want = priv && Crypto.available
        val renamed = HashMap<String, String>()
        for (im in obj.images) {
            val a = im.asset
            if (a in renamed) continue
            val bytes = Platform.readBytes("$root/assets/$a") ?: continue
            val right = if (want) a.startsWith(PRIVATE_ASSET) && isSealed(bytes) else !a.startsWith(PRIVATE_ASSET) && !isSealed(bytes)
            if (right) continue
            val name = storeAsset(unseal(bytes), a.substringAfterLast('.', "img"), want)
            if (name != a) renamed[a] = name
        }
        if (renamed.isEmpty()) return false
        val out = obj.copy(images = obj.images.map { im -> renamed[im.asset]?.let { im.copy(asset = it) } ?: im })
        Platform.writeBytesAtomic(f, seal(objJson.encodeToString(PageObjects.serializer(), out).encodeToByteArray(), priv))
        dao.page(pageId)?.let { dao.upsertPage(it.copy(updatedAt = Platform.nowMillis(), version = it.version + 1)) }
        pruneAssets(renamed.keys)
        return true
    }

    /** Writes image bytes as a plain or a private (encrypted) asset; returns its name. */
    private fun storeAsset(bytes: ByteArray, ext: String, priv: Boolean): String {
        val e = ext.lowercase().ifBlank { "img" }
        if (!priv || !Crypto.available) {
            val name = Sha256.hex(bytes) + "." + e
            val path = "$root/assets/$name"
            val have = Platform.readBytes(path)
            if (have == null || isSealed(have)) Platform.writeBytesAtomic(path, bytes)
            return name
        }
        val key = keyProvider() ?: throw LockedException()
        // Keyed, so the same picture doesn't give the same name as its plain copy.
        val name = PRIVATE_ASSET + Sha256.hex(Kdf.hmac(key, bytes)) + "." + e
        val path = "$root/assets/$name"
        val have = Platform.readBytes(path)
        if (have == null || !isSealed(have)) Platform.writeBytesAtomic(path, seal(bytes, true))
        return name
    }

    /**
     * Every asset name some page's objects.json uses (deleted pages included), or null if a locked
     * private page can't be read, so nothing can safely be removed.
     */
    suspend fun assetsInUse(): Set<String>? = withContext(Dispatchers.IO) {
        val used = HashSet<String>()
        for (p in dao.allPages()) {
            val raw = Platform.readBytes("$root/pages/${p.id}/objects.json") ?: continue
            val plain = try { unseal(raw) } catch (_: LockedException) { return@withContext null }
            try {
                objJson.decodeFromString(PageObjects.serializer(), plain.decodeToString()).images.forEach { used += it.asset }
            } catch (_: Exception) { return@withContext null }
        }
        used
    }

    /** Removes these asset files if no page uses them (sync then removes them from OneDrive too). */
    suspend fun pruneAssets(candidates: Set<String>) {
        if (candidates.isEmpty()) return
        val used = assetsInUse() ?: return
        for (a in candidates) if (a !in used) Platform.deleteFile("$root/assets/$a")
    }

    fun deleteAsset(name: String) = Platform.deleteFile("$root/assets/$name")

    val notebooks: Flow<List<NotebookEntity>> = dao.notebooks()
    val pages: Flow<List<PageEntity>> = dao.pages()
    val groups: Flow<List<GroupEntity>> = dao.groups()
    val folders: Flow<List<FolderEntity>> = dao.folders()
    val links: Flow<List<LinkEntity>> = dao.links()

    // ---- notebooks ----

    suspend fun createNotebook(name: String, code: String, subheading: String, description: String, colour: String): NotebookEntity {
        val now = Platform.nowMillis()
        val nb = NotebookEntity(
            id = newId(), code = code, name = name.ifBlank { "Untitled notebook" },
            subheading = subheading, description = description, colour = colour,
            createdAt = now, updatedAt = now,
        )
        dao.upsertNotebook(nb)
        return nb
    }

    suspend fun updateNotebook(nb: NotebookEntity) = dao.upsertNotebook(nb.copy(updatedAt = Platform.nowMillis()))

    suspend fun notebook(id: String): NotebookEntity? = dao.notebook(id)

    suspend fun pagesOfNotebook(id: String): List<PageEntity> = dao.pagesOf(id)

    /** Deleting a notebook keeps its pages: they become loose pages (XX). */
    suspend fun deleteNotebook(nb: NotebookEntity) {
        val now = Platform.nowMillis()
        dao.loosenPagesOf(nb.id, now)
        dao.upsertNotebook(nb.copy(deleted = true, updatedAt = now))
    }

    // ---- folders ----

    suspend fun createFolder(name: String): FolderEntity {
        val f = FolderEntity(id = newId(), name = name.ifBlank { "Folder" }, updatedAt = Platform.nowMillis())
        dao.upsertFolder(f)
        return f
    }

    suspend fun renameFolder(id: String, name: String) {
        val f = dao.folder(id) ?: return
        dao.upsertFolder(f.copy(name = name.ifBlank { f.name }, updatedAt = Platform.nowMillis()))
    }

    /** Deleting a folder keeps its notebooks; they just leave the folder. */
    suspend fun deleteFolder(id: String) {
        val f = dao.folder(id) ?: return
        val now = Platform.nowMillis()
        dao.clearFolder(id, now)
        dao.upsertFolder(f.copy(deleted = true, updatedAt = now))
    }

    suspend fun setNotebookFolder(id: String, folderId: String?) = dao.setNotebookFolder(id, folderId, Platform.nowMillis())

    suspend fun setNotebookShelved(id: String, shelved: Boolean) = dao.setNotebookShelved(id, shelved, Platform.nowMillis())

    suspend fun setNotebookPos(id: String, x: Float, y: Float) = dao.setNotebookPos(id, x, y)

    // ---- groups ----

    suspend fun createGroup(notebookId: String, name: String, colour: String): GroupEntity {
        val g = GroupEntity(id = newId(), notebookId = notebookId, name = name.ifBlank { "Group" }, colour = colour, updatedAt = Platform.nowMillis())
        dao.upsertGroup(g)
        return g
    }

    suspend fun updateGroup(id: String, name: String, colour: String) {
        val g = dao.group(id) ?: return
        dao.upsertGroup(g.copy(name = name.ifBlank { g.name }, colour = colour, updatedAt = Platform.nowMillis()))
    }

    /** Deleting a group keeps its pages; they just leave the group. */
    suspend fun deleteGroup(id: String) {
        val g = dao.group(id) ?: return
        val now = Platform.nowMillis()
        dao.clearGroup(id, now)
        dao.upsertGroup(g.copy(deleted = true, updatedAt = now))
    }

    // ---- pages ----

    suspend fun setPagePos(id: String, x: Float, y: Float) = dao.setPagePos(id, x, y)

    suspend fun setPageNotebook(id: String, notebookId: String?) = dao.setPageNotebook(id, notebookId, Platform.nowMillis())

    suspend fun setPageGroup(id: String, groupId: String?) = dao.setPageGroup(id, groupId, Platform.nowMillis())

    suspend fun createPage(notebookId: String?, paper: String): PageEntity {
        val now = Platform.nowMillis()
        val p = PageEntity(id = newId(), title = "Untitled page", notebookId = notebookId, pageDate = now, paper = paper, createdAt = now, updatedAt = now)
        dao.upsertPage(p)
        return p
    }

    suspend fun page(id: String): PageEntity? = dao.page(id)

    suspend fun updatePage(p: PageEntity) = dao.upsertPage(p.copy(updatedAt = Platform.nowMillis()))

    suspend fun deletePage(p: PageEntity) = dao.upsertPage(p.copy(deleted = true, updatedAt = Platform.nowMillis()))

    // ---- ink ----

    private fun chunkPath(pageId: String, idx: Int) = "pages/$pageId/chunk-${idx.toString().padStart(3, '0')}.ink"

    /** Loads every band of a page. Milestone 1 loads all bands; later milestones load only bands on screen. */
    suspend fun loadInk(pageId: String): List<Stroke> = withContext(Dispatchers.IO) {
        dao.chunks(pageId).flatMap { c ->
            Platform.readBytes("$root/${c.filePath}")?.let { bytes ->
                val plain = unseal(bytes) // throws LockedException if encrypted and locked
                try { InkCodec.decode(plain) } catch (_: Exception) { emptyList() }
            } ?: emptyList()
        }
    }

    /**
     * Rewrites only the bands in [dirtyBands]. Empty bands are removed.
     * Returns the new content fingerprint for the page.
     */
    suspend fun saveInk(page: PageEntity, strokes: List<Stroke>, dirtyBands: Set<Int>): Unit = withContext(Dispatchers.IO) {
        if (dirtyBands.isEmpty()) return@withContext
        val priv = effectivelyPrivate(dao.page(page.id) ?: page)
        val byBand = strokes.groupBy { it.band }
        for (idx in dirtyBands) {
            val inBand = byBand[idx].orEmpty()
            val rel = chunkPath(page.id, idx)
            if (inBand.isEmpty()) {
                Platform.deleteFile("$root/$rel")
                dao.deleteChunk(page.id, idx)
                continue
            }
            val bytes = seal(InkCodec.encode(inBand), priv)
            Platform.writeBytesAtomic("$root/$rel", bytes)
            dao.upsertChunk(
                ChunkEntity(
                    pageId = page.id, idx = idx, yTop = idx * BAND_H, yBottom = (idx + 1) * BAND_H,
                    filePath = rel, hash = Sha256.hex(bytes), version = page.version + 1,
                ),
            )
        }
        val fingerprint = Sha256.hex(dao.chunks(page.id).joinToString("|") { it.hash }.encodeToByteArray())
        val current = dao.page(page.id) ?: page
        dao.upsertPage(current.copy(contentHash = fingerprint, version = current.version + 1, updatedAt = Platform.nowMillis()))
    }

    // ---- text boxes and images (objects.json per page) ----

    private val objJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun loadObjects(pageId: String): PageObjects = withContext(Dispatchers.IO) {
        Platform.readBytes("$root/pages/$pageId/objects.json")?.let { bytes ->
            val plain = unseal(bytes)
            try { objJson.decodeFromString(PageObjects.serializer(), plain.decodeToString()) } catch (_: Exception) { null }
        } ?: PageObjects()
    }

    suspend fun saveObjects(pageId: String, objects: PageObjects) = withContext(Dispatchers.IO) {
        val path = "$root/pages/$pageId/objects.json"
        if (objects.texts.isEmpty() && objects.images.isEmpty()) Platform.deleteFile(path)
        else {
            val priv = dao.page(pageId)?.let { effectivelyPrivate(it) } ?: false
            Platform.writeBytesAtomic(path, seal(objJson.encodeToString(PageObjects.serializer(), objects).encodeToByteArray(), priv))
        }
        dao.page(pageId)?.let { dao.upsertPage(it.copy(updatedAt = Platform.nowMillis(), version = it.version + 1)) }
    }

    /**
     * Stores image bytes once and returns the asset file name: named by their SHA-256, or encrypted
     * under a keyed name for a private page ([priv]). Throws LockedException if locked.
     */
    suspend fun putAsset(bytes: ByteArray, ext: String, priv: Boolean = false): String =
        withContext(Dispatchers.IO) { storeAsset(bytes, ext, priv) }

    /** The image bytes, decrypted if it's a private page's image. Throws LockedException if locked. */
    suspend fun readAsset(name: String): ByteArray? = withContext(Dispatchers.IO) { Platform.readBytes("$root/assets/$name")?.let { unseal(it) } }

    /** Whether the page's images should be private ones. */
    suspend fun pagePrivate(pageId: String): Boolean = dao.page(pageId)?.let { effectivelyPrivate(it) } ?: false

    // ---- export / import (milestone 5) ----

    /** A page's ink bands as plain (decrypted) SGNK bytes, by band index. Throws LockedException if locked. */
    suspend fun plainChunks(pageId: String): List<Pair<Int, ByteArray>> = withContext(Dispatchers.IO) {
        dao.chunks(pageId).mapNotNull { c -> Platform.readBytes("$root/${c.filePath}")?.let { c.idx to unseal(it) } }
    }

    /** A page's objects.json as plain bytes, or null if it has none. */
    suspend fun plainObjects(pageId: String): ByteArray? = withContext(Dispatchers.IO) {
        Platform.readBytes("$root/pages/$pageId/objects.json")?.let { unseal(it) }
    }

    suspend fun folder(id: String): FolderEntity? = dao.folder(id)
    suspend fun group(id: String): GroupEntity? = dao.group(id)
    suspend fun importFolder(f: FolderEntity) = dao.upsertFolder(f)
    suspend fun importNotebook(n: NotebookEntity) = dao.upsertNotebook(n)
    suspend fun importGroup(g: GroupEntity) = dao.upsertGroup(g)
    suspend fun importLink(l: LinkEntity) = dao.upsertLink(l)

    /**
     * Writes an imported page: the row as given, then its bands and objects file, replacing any
     * it had. Encrypts if the page is (or its notebook is) private; throws LockedException if locked.
     */
    suspend fun importPage(p: PageEntity, bands: List<Pair<Int, ByteArray>>, objects: ByteArray?) = withContext(Dispatchers.IO) {
        dao.upsertPage(p)
        val priv = effectivelyPrivate(p)
        val keep = bands.map { it.first }.toSet()
        for (c in dao.chunks(p.id)) if (c.idx !in keep) {
            Platform.deleteFile("$root/${c.filePath}")
            dao.deleteChunk(p.id, c.idx)
        }
        for ((idx, plain) in bands) {
            val rel = chunkPath(p.id, idx)
            val bytes = seal(plain, priv)
            Platform.writeBytesAtomic("$root/$rel", bytes)
            dao.upsertChunk(ChunkEntity(p.id, idx, idx * BAND_H, (idx + 1) * BAND_H, rel, Sha256.hex(bytes), p.version))
        }
        val obj = "$root/pages/${p.id}/objects.json"
        if (objects == null) Platform.deleteFile(obj) else Platform.writeBytesAtomic(obj, seal(objects, priv))
    }

    /** Stores an imported asset under its own name if it isn't there yet. */
    suspend fun importAsset(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val path = "$root/assets/$name"
        if (Platform.readBytes(path) == null) Platform.writeBytesAtomic(path, bytes)
    }

    // ---- sync (milestone 6): files exactly as stored, encrypted or not ----

    suspend fun allFolders() = dao.allFolders()
    suspend fun allNotebooks() = dao.allNotebooks()
    suspend fun allGroups() = dao.allGroups()
    suspend fun allPages() = dao.allPages()
    suspend fun allLinks() = dao.allLinks()
    suspend fun allChunks() = dao.allChunks()
    suspend fun chunksOf(pageId: String) = dao.chunks(pageId)
    suspend fun upsertPageRaw(p: PageEntity) = dao.upsertPage(p)

    suspend fun readRaw(rel: String): ByteArray? = withContext(Dispatchers.IO) { Platform.readBytes("$root/$rel") }

    fun assetNames(): List<String> = Platform.listDir("$root/assets").filter { !it.startsWith(".") && !it.endsWith(".tmp") }

    /** Stores a band file as received from another device and records it. */
    suspend fun putChunkRaw(pageId: String, idx: Int, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val rel = chunkPath(pageId, idx)
        Platform.writeBytesAtomic("$root/$rel", bytes)
        val v = dao.page(pageId)?.version ?: 0
        dao.upsertChunk(ChunkEntity(pageId, idx, idx * BAND_H, (idx + 1) * BAND_H, rel, Sha256.hex(bytes), v))
    }

    suspend fun removeChunk(pageId: String, idx: Int) = withContext(Dispatchers.IO) {
        Platform.deleteFile("$root/${chunkPath(pageId, idx)}")
        dao.deleteChunk(pageId, idx)
    }

    /** Writes plain band bytes, encrypted if the page is private. Throws LockedException if locked. */
    suspend fun putChunkPlain(pageId: String, idx: Int, plain: ByteArray) {
        val priv = dao.page(pageId)?.let { effectivelyPrivate(it) } ?: false
        putChunkRaw(pageId, idx, seal(plain, priv))
    }

    suspend fun putObjectsRaw(pageId: String, bytes: ByteArray?) = withContext(Dispatchers.IO) {
        val path = "$root/pages/$pageId/objects.json"
        if (bytes == null) Platform.deleteFile(path) else Platform.writeBytesAtomic(path, bytes)
    }

    suspend fun putObjectsPlain(pageId: String, plain: ByteArray) {
        val priv = dao.page(pageId)?.let { effectivelyPrivate(it) } ?: false
        putObjectsRaw(pageId, seal(plain, priv))
    }

    /** Decrypts stored bytes if they're encrypted. Throws LockedException if locked. */
    fun open(bytes: ByteArray): ByteArray = unseal(bytes)

    /**
     * Re-encrypts every encrypted page file from key [old] to key [new]: used when this device
     * joins the master password of another device.
     */
    suspend fun rekey(old: ByteArray, new: ByteArray) = withContext(Dispatchers.IO) {
        fun redo(path: String): String? {
            val b = Platform.readBytes(path) ?: return null
            if (!isSealed(b)) return null
            val plain = Crypto.open(old, b.copyOfRange(4, b.size)) ?: return null
            val out = SEALED + Crypto.seal(new, plain)
            Platform.writeBytesAtomic(path, out)
            return Sha256.hex(out)
        }
        for (c in dao.allChunks()) redo("$root/${c.filePath}")?.let { dao.upsertChunk(c.copy(hash = it)) }
        for (p in dao.allPages()) {
            redo("$root/pages/${p.id}/objects.json")
            redo("$root/pages/${p.id}/inktext.json")
        }
    }

    // ---- recognised handwriting (milestone 7) ----

    /** Fingerprint of a page's ink as stored (same formula as the page's contentHash); "" if no ink. */
    suspend fun inkFingerprint(pageId: String): String {
        val c = dao.chunks(pageId)
        return if (c.isEmpty()) "" else Sha256.hex(c.joinToString("|") { it.hash }.encodeToByteArray())
    }

    /** The page's recognised text cache, decrypted. Throws LockedException if locked. */
    suspend fun readInkText(pageId: String): ByteArray? = withContext(Dispatchers.IO) {
        Platform.readBytes("$root/pages/$pageId/inktext.json")?.let { unseal(it) }
    }

    suspend fun writeInkText(pageId: String, plain: ByteArray) {
        val priv = dao.page(pageId)?.let { effectivelyPrivate(it) } ?: false
        val bytes = seal(plain, priv)
        withContext(Dispatchers.IO) { Platform.writeBytesAtomic("$root/pages/$pageId/inktext.json", bytes) }
    }

    /** Stores a page file other than ink bands as received through sync. */
    suspend fun putPageFileRaw(pageId: String, name: String, bytes: ByteArray?) = withContext(Dispatchers.IO) {
        val path = "$root/pages/$pageId/$name"
        if (bytes == null) Platform.deleteFile(path) else Platform.writeBytesAtomic(path, bytes)
    }

    // ---- links (one row per pair, pageA < pageB) ----

    /**
     * True if a page has ink, text boxes or images saved. Looks inside the files: opening a page can
     * leave an empty objects file, and erasing everything leaves empty ink bands. A locked private
     * page counts as having content (it can't be checked).
     */
    suspend fun hasContent(pageId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (loadInk(pageId).isNotEmpty()) return@withContext true
            val raw = Platform.readBytes("$root/pages/$pageId/objects.json") ?: return@withContext false
            val obj = try {
                objJson.decodeFromString(PageObjects.serializer(), unseal(raw).decodeToString())
            } catch (e: LockedException) { throw e } catch (_: Exception) { return@withContext raw.isNotEmpty() }
            obj.texts.any { it.text.isNotBlank() } || obj.images.isNotEmpty()
        } catch (_: LockedException) {
            true
        }
    }

    suspend fun link(a: String, b: String) {
        if (a == b) return
        val (x, y) = if (a < b) a to b else b to a
        dao.upsertLink(LinkEntity(x, y, Platform.nowMillis(), deleted = false))
    }

    suspend fun unlink(a: String, b: String) {
        val (x, y) = if (a < b) a to b else b to a
        dao.upsertLink(LinkEntity(x, y, Platform.nowMillis(), deleted = true))
    }

    companion object {
        /**
         * Opens a library: its files under [root] and its database at [dbFile] (null = the original
         * library's database, where it has always been).
         */
        fun open(root: String = Platform.dataDir(), dbFile: String? = null): Repository {
            Platform.makeDirs(root)
            val db = Platform.databaseBuilder(dbFile)
                .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(MIGRATION_1_2)
                .build()
            return Repository(db, root)
        }
    }
}
