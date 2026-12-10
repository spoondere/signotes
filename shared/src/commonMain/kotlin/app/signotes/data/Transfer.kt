package app.signotes.data

import app.signotes.model.suggestCode
import app.signotes.platform.Platform

/** What a move to another constellation did. */
class MoveResult(
    val pages: Int,
    /** The notebook's code if it had to change (its code was taken there), else null. */
    val newCode: String?,
)

/**
 * Moves notebooks and pages between constellations (two open libraries). Files are copied exactly as
 * stored: the master key is the same everywhere, so encrypted files stay valid. The source keeps
 * tombstones, so the move reaches other devices through sync.
 */
object Transfer {

    /** Moves a notebook with its pages and groups from [src] to [dst]. Throws LockedException if a private page's files can't be read. */
    suspend fun moveNotebook(src: Repository, dst: Repository, notebookId: String): MoveResult? {
        val nb = src.notebook(notebookId)?.takeIf { !it.deleted } ?: return null
        val now = Platform.nowMillis()
        val pages = src.pagesOfNotebook(notebookId).filter { !it.deleted }
        val groups = src.allGroups().filter { it.notebookId == notebookId && !it.deleted }

        // The code must be free there; folders belong to a constellation, so the notebook lands outside any.
        val taken = dst.allNotebooks().filter { !it.deleted && it.id != nb.id }.map { it.code }.toSet()
        val code = if (nb.code in taken) suggestCode(nb.name, taken) else nb.code
        dst.importNotebook(nb.copy(code = code, folderId = null, shelved = false, updatedAt = now))
        groups.forEach { dst.importGroup(it.copy(updatedAt = now)) }
        for (p in pages) copyPage(src, dst, p.copy(updatedAt = now))
        copyLinks(src, dst, pages.map { it.id }.toSet())

        // Leave tombstones behind.
        for (p in pages) removePage(src, p, now)
        groups.forEach { src.importGroup(it.copy(deleted = true, updatedAt = now)) }
        src.importNotebook(nb.copy(deleted = true, updatedAt = now))
        return MoveResult(pages.size, code.takeIf { it != nb.code })
    }

    /** Moves one loose page (no notebook) from [src] to [dst]. */
    suspend fun movePage(src: Repository, dst: Repository, pageId: String): MoveResult? {
        val p = src.page(pageId)?.takeIf { !it.deleted } ?: return null
        val now = Platform.nowMillis()
        copyPage(src, dst, p.copy(notebookId = null, folderId = null, groupId = null, updatedAt = now))
        copyLinks(src, dst, setOf(pageId))
        removePage(src, p, now)
        return MoveResult(1, null)
    }

    private suspend fun copyPage(src: Repository, dst: Repository, p: PageEntity) {
        // Images first: find them in the page's objects (needs the key for a private page).
        val assets = src.loadObjects(p.id).images.map { it.asset }.toSet()
        val have = dst.assetNames().toSet()
        // Copied as stored (a private page's images stay encrypted); copyPage puts them right after.
        for (a in assets) if (a !in have) src.readRaw("assets/$a")?.let { dst.importAsset(a, it) }
        dst.upsertPageRaw(p)
        for (c in src.chunksOf(p.id)) src.readRaw(c.filePath)?.let { dst.putChunkRaw(p.id, c.idx, it) }
        src.readRaw("pages/${p.id}/objects.json")?.let { dst.putObjectsRaw(p.id, it) }
        src.readRaw("pages/${p.id}/inktext.json")?.let { dst.putPageFileRaw(p.id, "inktext.json", it) }
        // Privacy follows where it lands: into a private constellation = encrypted; out of one, a page
        // that isn't private itself (or by its notebook) goes back to plain files.
        dst.convertPrivacy(p.id, dst.effectivelyPrivate(p))
    }

    /**
     * Links travel with the pages. A link to a page left behind is kept on both sides, so it can show
     * as a link into the other constellation.
     */
    private suspend fun copyLinks(src: Repository, dst: Repository, ids: Set<String>) {
        for (l in src.allLinks()) if (!l.deleted && (l.pageA in ids || l.pageB in ids)) dst.importLink(l)
    }

    private suspend fun removePage(src: Repository, p: PageEntity, now: Long) {
        for (c in src.chunksOf(p.id)) src.removeChunk(p.id, c.idx)
        src.putObjectsRaw(p.id, null)
        src.putPageFileRaw(p.id, "inktext.json", null)
        src.upsertPageRaw(p.copy(deleted = true, updatedAt = now))
    }
}
