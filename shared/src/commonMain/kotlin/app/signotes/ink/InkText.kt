package app.signotes.ink

import app.signotes.data.PageEntity
import app.signotes.data.Repository
import app.signotes.model.Stroke
import app.signotes.model.Tool
import app.signotes.platform.Handwriting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.min

/** One recognised line (or column piece of a line), with its box in page units. */
@Serializable
data class InkLine(val l: Float, val t: Float, val r: Float, val b: Float, val text: String)

/**
 * Cached recognition for a page: <data>/pages/<id>/inktext.json (encrypted for private pages).
 * [ink] fingerprints the ink it came from, so it's redone only when the ink changes. It syncs,
 * so other devices (and desktop, which can't recognise yet) can search it without redoing it.
 */
@Serializable
data class PageInkText(val ink: String, val lang: String, val lines: List<InkLine>) {
    val text: String get() = lines.joinToString("\n") { it.text }
}

private val json = Json { ignoreUnknownKeys = true }

/** A group of strokes that reads as one line. */
class StrokeLine(val strokes: List<Stroke>) {
    val l = strokes.minOf { it.minX }
    val t = strokes.minOf { it.minY }
    val r = strokes.maxOf { it.maxX }
    val b = strokes.maxOf { it.maxY }
}

/** Splits a page's writing into lines, top to bottom, ready to recognise one by one. */
object LineFinder {
    /** Strokes that are writing: not highlighter, fill or eraser, and not tall drawings. */
    private fun writing(s: Stroke) = (s.tool == Tool.Pen || s.tool == Tool.Pencil || s.tool == Tool.Marker) &&
        s.fill == null && s.points.isNotEmpty() && (s.maxY - s.minY) < 260f

    fun lines(all: List<Stroke>): List<StrokeLine> {
        val strokes = all.filter(::writing)
        if (strokes.isEmpty()) return emptyList()
        class L(var t: Float, var b: Float, val members: MutableList<Stroke>)
        val lines = ArrayList<L>()
        // Big strokes make the lines; dots, accents and commas join the nearest line afterwards.
        val (big, small) = strokes.partition { it.maxY - it.minY >= 14f }
        for (s in big.sortedBy { (it.minY + it.maxY) / 2 }) {
            val h = s.maxY - s.minY
            val best = lines.maxByOrNull { overlap(it.t, it.b, s.minY, s.maxY) }
            if (best != null && overlap(best.t, best.b, s.minY, s.maxY) > 0.4f * min(h, best.b - best.t)) {
                best.t = min(best.t, s.minY); best.b = max(best.b, s.maxY); best.members += s
            } else lines += L(s.minY, s.maxY, mutableListOf(s))
        }
        for (s in small) {
            val cy = (s.minY + s.maxY) / 2
            val near = lines.minByOrNull { if (cy in it.t..it.b) 0f else min(kotlin.math.abs(cy - it.t), kotlin.math.abs(cy - it.b)) }
            val d = near?.let { if (cy in it.t..it.b) 0f else min(kotlin.math.abs(cy - it.t), kotlin.math.abs(cy - it.b)) } ?: Float.MAX_VALUE
            if (near != null && d < max(24f, (near.b - near.t) * 0.6f)) near.members += s
            else lines += L(s.minY, s.maxY, mutableListOf(s))
        }
        // Split each line where there is a wide gap (two columns side by side).
        val out = ArrayList<StrokeLine>()
        for (line in lines) {
            val h = (line.b - line.t).coerceAtLeast(20f)
            val byX = line.members.sortedBy { it.minX }
            var cur = ArrayList<Stroke>()
            var right = Float.NEGATIVE_INFINITY
            for (s in byX) {
                if (cur.isNotEmpty() && s.minX - right > 3.5f * h) { out += StrokeLine(cur); cur = ArrayList() }
                cur += s
                right = max(right, s.maxX)
            }
            if (cur.isNotEmpty()) out += StrokeLine(cur)
        }
        return out.sortedWith(compareBy({ ((it.t + it.b) / 2 / 40f).toInt() }, { it.l }))
    }

    private fun overlap(a0: Float, a1: Float, b0: Float, b1: Float) = min(a1, b1) - max(a0, b0)
}

/** Recognises lines of strokes into [InkLine]s. Null if recognition isn't possible here. */
suspend fun recognise(lang: String, strokes: List<Stroke>): List<InkLine>? =
    recogniseWithStrokes(lang, strokes)?.map { it.first }

/** Like [recognise], with the strokes each line came from (strokes that aren't writing are in none). */
suspend fun recogniseWithStrokes(lang: String, strokes: List<Stroke>): List<Pair<InkLine, List<Stroke>>>? {
    if (!Handwriting.available) return null
    val out = ArrayList<Pair<InkLine, List<Stroke>>>()
    var pre = ""
    for (line in LineFinder.lines(strokes)) {
        // Strokes in the order they were written, as the recogniser expects.
        val ordered = line.strokes.sortedBy { strokes.indexOf(it) }
        val text = Handwriting.recognize(lang, ordered, line.r - line.l + 40f, (line.b - line.t) * 1.6f + 20f, pre) ?: continue
        if (text.isBlank()) continue
        out += InkLine(line.l, line.t, line.r, line.b, text.trim()) to line.strokes
        pre = text
    }
    return out
}

/**
 * Keeps recognised text for every page: loads the cache, finds pages whose ink changed,
 * recognises them one at a time in the background, and serves the text to search and export.
 */
class InkIndex(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val lang: () -> String,
    private val enabled: () -> Boolean,
    private val onChange: (Map<String, String>) -> Unit,
) {
    private val text = HashMap<String, String>()
    private val queue = LinkedHashSet<String>()
    private var worker: Job? = null
    var modelReady = false
        private set
    var pending: Int = 0
        private set

    /** Lowercased recognised text of a page ("" if none). */
    fun textOf(pageId: String): String = text[pageId] ?: ""

    private fun publish() = onChange(HashMap(text))

    suspend fun load(pageId: String): PageInkText? = try {
        repo.readInkText(pageId)?.let { json.decodeFromString(PageInkText.serializer(), it.decodeToString()) }
    } catch (_: Repository.LockedException) { null } catch (_: Exception) { null }

    /** Reads cached text for all pages and queues those whose ink changed since. */
    suspend fun refresh(pages: List<PageEntity>) {
        modelReady = Handwriting.available && enabled() && Handwriting.isReady(lang())
        for (p in pages) {
            if (p.deleted) { text.remove(p.id); continue }
            val cached = load(p.id)
            if (cached != null) text[p.id] = cached.text.lowercase()
            val fp = repo.inkFingerprint(p.id)
            if (fp.isEmpty()) { text.remove(p.id); continue }
            if (cached == null || cached.ink != fp || cached.lang != lang()) queue += p.id
        }
        publish()
        kick()
    }

    /** Re-reads the cache for pages that changed through sync or import. */
    suspend fun reload(ids: Collection<String>) {
        for (id in ids) {
            val c = load(id)
            if (c != null) text[id] = c.text.lowercase() else text.remove(id)
            queue += id
        }
        publish()
        kick()
    }

    /** A page's ink was saved: recognise it again after a short pause. */
    fun touched(pageId: String) {
        queue += pageId
        kick(delayMs = 4_000)
    }

    fun setModelReady(ready: Boolean) { modelReady = ready; kick() }

    private fun kick(delayMs: Long = 500) {
        if (!modelReady || !enabled() || worker?.isActive == true) { pending = queue.size; return }
        worker = scope.launch {
            delay(delayMs)
            while (queue.isNotEmpty() && modelReady && enabled()) {
                val id = queue.first().also { queue.remove(it) }
                pending = queue.size
                indexPage(id)
            }
            pending = queue.size
        }
    }

    private suspend fun indexPage(id: String) {
        val page = repo.page(id) ?: return
        if (page.deleted) return
        val strokes = try { repo.loadInk(id) } catch (_: Repository.LockedException) { return }
        val fp = repo.inkFingerprint(id)
        val l = lang()
        if (load(id)?.let { it.ink == fp && it.lang == l } == true) return
        val lines = recognise(l, strokes) ?: return
        val result = PageInkText(fp, l, lines)
        try {
            repo.writeInkText(id, json.encodeToString(PageInkText.serializer(), result).encodeToByteArray())
        } catch (_: Repository.LockedException) { return }
        if (lines.isEmpty()) text.remove(id) else text[id] = result.text.lowercase()
        publish()
    }
}
