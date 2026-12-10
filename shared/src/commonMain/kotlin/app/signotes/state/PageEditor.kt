package app.signotes.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.signotes.data.Repository
import app.signotes.model.Box
import app.signotes.model.ImageRef
import app.signotes.model.PageObjects
import app.signotes.model.Stroke
import app.signotes.model.TextBox
import app.signotes.model.baseStyle
import app.signotes.model.allMatch
import app.signotes.model.styleAt
import app.signotes.model.edited
import app.signotes.model.restyled
import app.signotes.model.CharStyle
import app.signotes.model.box
import app.signotes.model.newId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SaveState { Saved, Saving, Error }

/**
 * One open page: ink strokes, text boxes and images, the selection, undo history and scroll.
 * One editor per open tab, so switching tabs keeps undo and scroll.
 *
 * Every edit is a [Change] (things removed, things added). Undo applies the inverse change.
 * Autosave: changed ink bands and the objects file are written 600 ms after the last change.
 */
class PageEditor(
    val pageId: String,
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val onSaveState: (SaveState) -> Unit,
) {
    var strokes by mutableStateOf<List<Stroke>>(emptyList())
        private set
    var texts by mutableStateOf<List<TextBox>>(emptyList())
        private set
    var images by mutableStateOf<List<ImageRef>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var missing by mutableStateOf(false)
        private set

    /** Edits not yet written to disk (sync leaves this page for its next round). */
    val dirty: Boolean get() = dirtyBands.isNotEmpty() || objectsDirty || editingText != null

    /** Replaced by a fresh editor after sync changed the page; a retired editor no longer saves. */
    private var retired = false

    fun retire() { retired = true; saveJob?.cancel() }

    /** The page is encrypted and the master key isn't unlocked. */
    var locked by mutableStateOf(false)
        private set

    /** Scroll position in page units, kept per tab. */
    var scrollY by mutableFloatStateOf(0f)

    /** Sideways scroll in page units; only non-zero when zoomed in. */
    var scrollX by mutableFloatStateOf(0f)

    /** Page zoom: 1 = page width fits the screen, up to [MAX_ZOOM]. Kept per tab. */
    var zoom by mutableFloatStateOf(1f)

    /** A zoom asked for from the keyboard; the canvas applies it about the middle of the view and clears it. */
    var zoomCmd by mutableStateOf<Float?>(null)

    /** Ids of selected strokes, text boxes and images. */
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Text box being typed into, if any. */
    var editingText by mutableStateOf<String?>(null)
        private set
    private var editOriginal: TextBox? = null

    private class Change(
        val rmS: List<Stroke> = emptyList(), val addS: List<Stroke> = emptyList(),
        val rmT: List<TextBox> = emptyList(), val addT: List<TextBox> = emptyList(),
        val rmI: List<ImageRef> = emptyList(), val addI: List<ImageRef> = emptyList(),
    ) {
        fun inverse() = Change(addS, rmS, addT, rmT, addI, rmI)
        val empty get() = rmS.isEmpty() && addS.isEmpty() && rmT.isEmpty() && addT.isEmpty() && rmI.isEmpty() && addI.isEmpty()
    }

    private val undoStack = ArrayDeque<Change>()
    private val redoStack = ArrayDeque<Change>()
    private var historyTick by mutableIntStateOf(0)
    val canUndo: Boolean get() { historyTick; return undoStack.isNotEmpty() }
    val canRedo: Boolean get() { historyTick; return redoStack.isNotEmpty() }

    private val dirtyBands = mutableSetOf<Int>()
    private var objectsDirty = false
    private var saveJob: Job? = null
    private val saveLock = Mutex()
    private var erasing: MutableList<Stroke>? = null

    fun load() {
        scope.launch {
            val page = repo.page(pageId)
            if (page == null || page.deleted) {
                missing = true
                loaded = true
                return@launch
            }
            try {
                strokes = repo.loadInk(pageId)
                val o = repo.loadObjects(pageId)
                texts = o.texts
                images = o.images
            } catch (_: Repository.LockedException) {
                locked = true
            }
            loaded = true
        }
    }

    // ------------------------------------------------------------------ changes and history

    private fun applyChange(c: Change, record: Boolean) {
        if (c.empty) return
        if (c.rmS.isNotEmpty() || c.addS.isNotEmpty()) {
            val rm = c.rmS.mapTo(HashSet()) { it.id }
            strokes = strokes.filterNot { it.id in rm } + c.addS
            dirtyBands += c.rmS.map { it.band }
            dirtyBands += c.addS.map { it.band }
        }
        if (c.rmT.isNotEmpty() || c.addT.isNotEmpty()) {
            val rm = c.rmT.mapTo(HashSet()) { it.id }
            texts = texts.filterNot { it.id in rm } + c.addT
            objectsDirty = true
        }
        if (c.rmI.isNotEmpty() || c.addI.isNotEmpty()) {
            val rm = c.rmI.mapTo(HashSet()) { it.id }
            images = images.filterNot { it.id in rm } + c.addI
            objectsDirty = true
        }
        if (record) push(c)
        scheduleSave()
    }

    private fun push(c: Change) {
        undoStack.addLast(c)
        if (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear()
        historyTick++
    }

    fun undo() {
        endTextEdit()
        val c = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(c)
        historyTick++
        selection = emptySet()
        applyChange(c.inverse(), record = false)
    }

    fun redo() {
        endTextEdit()
        val c = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(c)
        historyTick++
        selection = emptySet()
        applyChange(c, record = false)
    }

    // ------------------------------------------------------------------ ink

    /** Called after each new stroke (auto-convert listens). */
    var onStrokeAdded: ((Stroke) -> Unit)? = null

    fun addStroke(s: Stroke) {
        applyChange(Change(addS = listOf(s)), record = true)
        onStrokeAdded?.invoke(s)
    }

    /** The text box auto-convert made last, so the next words can join it. */
    private var lastAuto: String? = null

    /**
     * Auto-convert: replaces the strokes [rm] with [text] (recognised lines [lines], box in page units).
     * Words written just after the previous auto text box, on its line or the next one, are added to
     * that box instead of starting a new one. One undo step brings the ink back.
     */
    fun insertRecognised(rm: List<Stroke>, lines: List<app.signotes.ink.InkLine>, template: TextBox) {
        val present = strokes.map { it.id }.toSet()
        val gone = rm.filter { it.id in present }
        if (gone.isEmpty() || lines.isEmpty()) return
        val l = lines.minOf { it.l }; val t = lines.minOf { it.t }; val r = lines.maxOf { it.r }
        val heights = lines.map { it.b - it.t }.sorted()
        val size = (heights[heights.size / 2] * 0.62f).coerceIn(16f, 90f)
        val text = lines.joinToString("\n") { it.text }
        val prev = lastAuto?.let { id -> texts.firstOrNull { it.id == id } }
        if (prev != null && editingText != prev.id) {
            val lineH = prev.size * 1.35f
            val prevBottom = prev.y + (prev.text.count { it == '\n' } + 1) * lineH
            val firstH = lines.first().b - lines.first().t
            val sameLine = t < prevBottom && t + firstH > prevBottom - lineH && l > prev.x && l - (prev.x + prev.w) < 4 * lineH
            val nextLine = t >= prevBottom - lineH * 0.5f && t - prevBottom < lineH * 1.5f && kotlin.math.abs(l - prev.x) < 140f
            if (sameLine || nextLine) {
                val n = prev.copy(text = prev.text + (if (sameLine) " " else "\n") + text, w = maxOf(prev.w, (r - prev.x) * 1.25f + 40f))
                applyChange(Change(rmS = gone, rmT = listOf(prev), addT = listOf(n)), record = true)
                return
            }
        }
        val box = template.copy(id = newId(), x = l, y = t, w = maxOf((r - l) * 1.25f + 40f, 160f), size = size, text = text)
        applyChange(Change(rmS = gone, addT = listOf(box)), record = true)
        lastAuto = box.id
    }

    fun beginErase() {
        erasing = mutableListOf()
    }

    /** Removes strokes touched by the eraser at (x, y) with radius r, in page units. */
    fun eraseAt(x: Float, y: Float, r: Float) {
        val hit = strokes.filter { s -> strokeNear(s, x, y, r) }
        if (hit.isEmpty()) return
        applyChange(Change(rmS = hit), record = false)
        erasing?.addAll(hit)
    }

    fun endErase() {
        val removed = erasing ?: return
        erasing = null
        if (removed.isNotEmpty()) push(Change(rmS = removed.toList()))
    }

    private fun strokeNear(s: Stroke, x: Float, y: Float, r: Float): Boolean {
        val pad = r + s.width / 2f
        if (x < s.minX - pad || x > s.maxX + pad || y < s.minY - pad || y > s.maxY + pad) return false
        if (s.fill != null && pointInPolygon(x, y, s.points.map { it.x to it.y })) return true
        return s.points.any { p -> val dx = p.x - x; val dy = p.y - y; dx * dx + dy * dy <= pad * pad }
    }

    // ------------------------------------------------------------------ selection

    fun clearSelection() { selection = emptySet() }

    /** Picks the top-most object under (x, y): image or text first, then ink. */
    fun selectAt(x: Float, y: Float, tolerance: Float): Boolean {
        val img = images.lastOrNull { it.box().contains(x, y) }
        val txt = texts.lastOrNull { it.box().contains(x, y, 6f) }
        val stroke = strokes.lastOrNull { strokeNear(it, x, y, tolerance) }
        val id = txt?.id ?: img?.id ?: stroke?.id
        selection = if (id != null) setOf(id) else emptySet()
        return id != null
    }

    /** Lasso: ink with at least half its points inside, text and images whose centre is inside. */
    fun selectInPolygon(poly: List<Pair<Float, Float>>) {
        if (poly.size < 3) { selection = emptySet(); return }
        val ids = HashSet<String>()
        for (s in strokes) {
            val inside = s.points.count { pointInPolygon(it.x, it.y, poly) }
            if (inside * 2 >= s.points.size) ids += s.id
        }
        for (t in texts) { val b = t.box(); if (pointInPolygon((b.l + b.r) / 2, (b.t + b.b) / 2, poly)) ids += t.id }
        for (i in images) { val b = i.box(); if (pointInPolygon((b.l + b.r) / 2, (b.t + b.b) / 2, poly)) ids += i.id }
        selection = ids
    }

    fun selectedBox(): Box? {
        val sel = selection
        if (sel.isEmpty()) return null
        var b: Box? = null
        strokes.filter { it.id in sel }.forEach { b = b?.union(it.box()) ?: it.box() }
        texts.filter { it.id in sel }.forEach { b = b?.union(it.box()) ?: it.box() }
        images.filter { it.id in sel }.forEach { b = b?.union(it.box()) ?: it.box() }
        return b
    }

    val selectedStrokes get() = strokes.filter { it.id in selection }
    val selectedTexts get() = texts.filter { it.id in selection }
    val selectedImages get() = images.filter { it.id in selection }

    fun moveSelection(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        val s = selectedStrokes; val t = selectedTexts; val i = selectedImages
        val ns = s.map { it.moved(dx, dy, newId()) }
        val nt = t.map { it.copy(x = it.x + dx, y = it.y + dy) }
        val ni = i.map { it.copy(x = it.x + dx, y = it.y + dy) }
        applyChange(Change(rmS = s, addS = ns, rmT = t, addT = nt, rmI = i, addI = ni), record = true)
        selection = (ns.map { it.id } + nt.map { it.id } + ni.map { it.id }).toSet()
    }

    fun recolourSelection(color: Int) {
        val s = selectedStrokes; val t = selectedTexts
        if (s.isEmpty() && t.isEmpty()) return
        val ns = s.map { it.recoloured(color, newId()) }
        val nt = t.map { it.copy(color = color) }
        applyChange(Change(rmS = s, addS = ns, rmT = t, addT = nt), record = true)
        selection = (ns.map { it.id } + nt.map { it.id } + selectedImages.map { it.id }).toSet()
    }

    /** Nothing on the page: no ink, text or images. */
    val isEmpty: Boolean get() = strokes.isEmpty() && texts.isEmpty() && images.isEmpty()

    /** Removes everything on the page (ink, text boxes, images). One undo step brings it all back. */
    fun clearPage() {
        endTextEdit()
        selection = emptySet()
        applyChange(Change(rmS = strokes, rmT = texts, rmI = images), record = true)
    }

    fun deleteSelection() {
        applyChange(Change(rmS = selectedStrokes, rmT = selectedTexts, rmI = selectedImages), record = true)
        selection = emptySet()
    }

    /**
     * Replaces the selected ink with a text box holding [text] at the selection's top left,
     * [size] page units tall per line. One undo step.
     */
    fun convertSelectionToText(text: String, size: Float, template: TextBox) {
        val box = selectedBox() ?: return
        val rm = selectedStrokes
        if (rm.isEmpty() || text.isBlank()) return
        val t = template.copy(id = newId(), x = box.l, y = box.t, w = maxOf(box.r - box.l + 40f, 160f), size = size, text = text)
        applyChange(Change(rmS = rm, addT = listOf(t)), record = true)
        selection = setOf(t.id)
    }

    fun duplicateSelection() {
        val off = 30f
        val ns = selectedStrokes.map { it.moved(off, off, newId()) }
        val nt = selectedTexts.map { it.copy(id = newId(), x = it.x + off, y = it.y + off) }
        val ni = selectedImages.map { it.copy(id = newId(), x = it.x + off, y = it.y + off) }
        applyChange(Change(addS = ns, addT = nt, addI = ni), record = true)
        selection = (ns.map { it.id } + nt.map { it.id } + ni.map { it.id }).toSet()
    }

    fun resizeImage(id: String, newW: Float) {
        val img = images.firstOrNull { it.id == id } ?: return
        val w = newW.coerceIn(40f, 2000f)
        val n = img.copy(w = w, h = img.h * (w / img.w))
        applyChange(Change(rmI = listOf(img), addI = listOf(n)), record = true)
    }

    fun setTextSize(size: Float) {
        val t = selectedTexts
        if (t.isEmpty()) return
        // Sized runs scale with the box, so a heading stays bigger than the rest.
        applyChange(Change(rmT = t, addT = t.map { b ->
            val f = size.coerceIn(8f, 120f) / b.size
            b.restyled(0, 0) { it.copy(size = (it.size * f).coerceIn(8f, 160f)) }
        }), record = true)
    }

    // ------------------------------------------------------------------ images

    fun addImage(asset: String, imgW: Int, imgH: Int, centreX: Float, centreY: Float) {
        val w = minOf(420f, imgW.toFloat().coerceAtLeast(40f))
        val h = w * imgH / imgW.coerceAtLeast(1)
        val ref = ImageRef(newId(), centreX - w / 2, centreY - h / 2, w, h, asset)
        applyChange(Change(addI = listOf(ref)), record = true)
        selection = setOf(ref.id)
    }

    // ------------------------------------------------------------------ text

    /** Starts a new, empty text box at (x, y) styled like [template]; it is only kept if something is typed. */
    fun beginNewText(x: Float, y: Float, width: Float, template: TextBox) {
        endTextEdit()
        val t = template.copy(id = newId(), x = x, y = y, w = width, text = "")
        texts = texts + t
        editOriginal = null
        editingText = t.id
        textSel = androidx.compose.ui.text.TextRange(0)
        selection = emptySet()
    }

    fun beginEditText(id: String) {
        endTextEdit()
        val t = texts.firstOrNull { it.id == id } ?: return
        editOriginal = t
        editingText = id
        textSel = androidx.compose.ui.text.TextRange(t.text.length)
        selection = emptySet()
    }

    /** The selection (or caret) in the box being typed in: formatting applies to it. */
    var textSel by mutableStateOf(androidx.compose.ui.text.TextRange(0))

    /** Whether the editing field has the keyboard focus. */
    var textFocused = false
        private set

    /** Bumped when formatting changes the box being typed in: the field takes back the cursor and [textSel]. */
    var textRefocus by mutableIntStateOf(0)
        private set

    // A selection collapsed by the field itself as it lost focus (desktop: clicking the side panel),
    // so the formatting can still apply to it.
    private var collapsedFrom: androidx.compose.ui.text.TextRange? = null
    private var collapsedAt = 0L

    /** Every change from the editing field: text and selection. */
    fun onFieldValue(text: String, sel: androidx.compose.ui.text.TextRange) {
        val box = editingBox
        val sameText = box != null && box.text == text
        if (sameText && sel.collapsed && !textSel.collapsed) {
            if (!textFocused) return // the field dropping the selection on blur: keep it
            collapsedFrom = textSel
            collapsedAt = app.signotes.platform.Platform.nowMillis()
        }
        textSel = sel
        updateEditingText(text)
    }

    fun onFieldFocus(focused: Boolean) {
        textFocused = focused
        if (!focused) {
            val from = collapsedFrom
            if (from != null && textSel.collapsed && app.signotes.platform.Platform.nowMillis() - collapsedAt < 400) textSel = from
        }
        collapsedFrom = null
    }

    fun updateEditingText(text: String) {
        val id = editingText ?: return
        texts = texts.map { if (it.id == id && it.text != text) it.edited(text) else it }
    }

    /**
     * Sync and autosave call this instead of ending the edit: the text typed so far is saved, and
     * typing carries on undisturbed (the undo step is still recorded when the edit ends).
     */
    fun checkpointText() {
        if (editingText != null) objectsDirty = true
    }

    fun endTextEdit() {
        val id = editingText ?: return
        editingText = null
        val now = texts.firstOrNull { it.id == id }
        val orig = editOriginal
        editOriginal = null
        when {
            now == null -> Unit
            now.text.isBlank() -> {
                texts = texts.filterNot { it.id == id }
                if (orig != null) { push(Change(rmT = listOf(orig))); objectsDirty = true; scheduleSave() }
            }
            orig == null -> { push(Change(addT = listOf(now))); objectsDirty = true; scheduleSave() }
            orig != now -> { push(Change(rmT = listOf(orig), addT = listOf(now))); objectsDirty = true; scheduleSave() }
        }
    }

    /**
     * Typeface, bold, italic, underline, strikethrough, colour or size. In the box being typed in it
     * applies to the selected text only (the whole box when nothing is selected); boxes picked with
     * Select change as a whole.
     */
    fun styleText(op: (CharStyle) -> CharStyle) {
        val id = editingText
        if (id != null) {
            val r = textSel
            texts = texts.map { if (it.id == id) it.restyled(r.min, r.max, op) else it }
            objectsDirty = true
            scheduleSave()
            textRefocus++
        }
        val sel = selectedTexts
        if (sel.isNotEmpty()) applyChange(Change(rmT = sel, addT = sel.map { it.restyled(0, 0, op) }), record = true)
    }

    /** Whether there's text to format: a box being typed in, or selected boxes. */
    val hasTextTarget: Boolean get() = editingText != null || selectedTexts.isNotEmpty()

    /** The style the panel shows: the selection's in the box being typed in, else the first selected box's. */
    fun targetStyle(): CharStyle? {
        editingBox?.let { return it.styleAt(textSel.min, textSel.max) }
        return selectedTexts.firstOrNull()?.baseStyle
    }

    /** Whether every targeted character matches [test] (for the B / I / U / S toggles). */
    fun targetAll(test: (CharStyle) -> Boolean): Boolean? {
        editingBox?.let { return it.allMatch(textSel.min, textSel.max, test) }
        val sel = selectedTexts
        if (sel.isEmpty()) return null
        return sel.all { it.allMatch(0, 0, test) }
    }

    val editingBox: TextBox? get() = editingText?.let { id -> texts.firstOrNull { it.id == id } }

    fun textAt(x: Float, y: Float): TextBox? = texts.lastOrNull { it.box().contains(x, y, 6f) }

    // ------------------------------------------------------------------ autosave

    private fun scheduleSave() {
        onSaveState(SaveState.Saving)
        // Restart the quiet-period timer, but never cancel a write that has already started.
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(600)
            scope.launch { flush() }
        }
    }

    /** Writes dirty bands and the objects file now. Safe to call any time. */
    suspend fun flush() {
        saveLock.withLock {
            if (retired) return
            if (dirtyBands.isEmpty() && !objectsDirty) return
            val bands = dirtyBands.toSet()
            val objs = objectsDirty
            dirtyBands.clear()
            objectsDirty = false
            val page = repo.page(pageId) ?: return
            try {
                if (bands.isNotEmpty()) repo.saveInk(page, strokes, bands)
                if (objs) repo.saveObjects(pageId, PageObjects(texts = texts.filter { it.text.isNotBlank() }, images = images))
                if (dirtyBands.isEmpty() && !objectsDirty) onSaveState(SaveState.Saved)
            } catch (e: CancellationException) {
                dirtyBands += bands; if (objs) objectsDirty = true
                throw e
            } catch (e: Exception) {
                dirtyBands += bands; if (objs) objectsDirty = true
                onSaveState(SaveState.Error)
                saveJob = scope.launch {
                    delay(5000)
                    scope.launch { flush() }
                }
            }
        }
    }

    companion object {
        /** Ray-casting point-in-polygon test. */
        fun pointInPolygon(x: Float, y: Float, poly: List<Pair<Float, Float>>): Boolean {
            var inside = false
            var j = poly.size - 1
            for (i in poly.indices) {
                val (xi, yi) = poly[i]
                val (xj, yj) = poly[j]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi + 1e-9f) + xi) inside = !inside
                j = i
            }
            return inside
        }
    }
}

/** Page zoom limits: 1 = fit width. */
/** Zoomed out to half: the page sits in the middle with room around it. 1 = page width fits. */
const val MIN_ZOOM = 0.5f
const val MAX_ZOOM = 5f
