package app.signotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.data.NotebookEntity
import app.signotes.model.dotDate
import app.signotes.state.AppState

val SHELF_WIDTH: Dp = 268.dp

/**
 * The shelf: a hideable pane left of the map holding archived notebooks.
 * Drag a notebook tile from the map onto it to shelve; drag a book off it onto the map
 * (or tap it to open) to bring it back.
 */
@Composable
fun ShelfPane(
    state: AppState,
    data: LibraryData,
    /** A notebook on the map is being dragged over the pane. */
    dropping: Boolean,
    /** A book is being dragged off the shelf: its id and the pointer in root coordinates (null = drag ended). */
    onDrag: (String?, Offset) -> Unit,
    /** Released at this root position. */
    onDrop: (String, Offset) -> Unit,
    onClose: () -> Unit,
) {
    val shelved = data.notebooks.filter { it.shelved }.sortedBy { it.name.lowercase() }
    Column(
        Modifier.width(SHELF_WIDTH).fillMaxHeight()
            .background(if (dropping) Sg.acc.copy(alpha = 0.12f) else Sg.bg)
            .border(if (dropping) 3.dp else 1.5.dp, if (dropping) Sg.acc else Sg.ink),
    ) {
        Row(Modifier.fillMaxWidth().bottomRule().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Shelf", Modifier.weight(1f), weight = FontWeight.Bold, size = 16.sp)
            Txt("${shelved.size}", Modifier.padding(end = 6.dp), size = 12.sp, color = Sg.mute)
            Box(Modifier.size(36.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) { Txt("‹", size = 18.sp) }
        }
        val shelfScroll = rememberScrollState()
        Column(Modifier.weight(1f).fillMaxWidth().middleDragScroll(shelfScroll).verticalScroll(shelfScroll).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shelved.isEmpty()) {
                Txt(
                    if (dropping) "Let go to shelve it." else "Drag a notebook here to shelve it. Shelved notebooks leave the map; drag one back out, or tap it, to return it.",
                    size = 12.sp, color = Sg.mute,
                )
            }
            shelved.forEach { nb -> Book(state, nb, data.pagesIn(nb.id).size, onDrag, onDrop) }
            if (dropping && shelved.isNotEmpty()) Box(Modifier.fillMaxWidth().height(52.dp).border(2.dp, Sg.acc), contentAlignment = Alignment.Center) {
                Txt("Let go to shelve", size = 12.sp, color = Sg.acc)
            }
        }
    }
}

/** One shelved notebook: a spine in its colour. Tap to open (returns it to the map), drag to put it back. */
@Composable
private fun Book(state: AppState, nb: NotebookEntity, pages: Int, onDrag: (String?, Offset) -> Unit, onDrop: (String, Offset) -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var last by remember { mutableStateOf(Offset.Zero) }
    Row(
        Modifier.fillMaxWidth().height(56.dp)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .border(1.5.dp, Sg.ink).background(Sg.bg)
            .pointerInput(nb.id) {
                // Sideways starts the drag (up and down still scroll the shelf); then it follows the pointer freely.
                detectHorizontalDragGestures(
                    onDragStart = { o -> last = origin + o; onDrag(nb.id, last) },
                    onHorizontalDrag = { ch, _ -> ch.consume(); last = origin + ch.position; onDrag(nb.id, last) },
                    onDragEnd = { onDrop(nb.id, last); onDrag(null, last) },
                    onDragCancel = { onDrag(null, last) },
                )
            }
            .clickable { state.enterNotebook(nb.id) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(12.dp).fillMaxHeight().background(parseHex(nb.colour) ?: Sg.mute))
        Txt(nb.code, Modifier.padding(start = 10.dp).width(30.dp), weight = FontWeight.Bold, size = 14.sp)
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(nb.name, Modifier.weight(1f, fill = false), weight = FontWeight.Medium, size = 13.sp, maxLines = 1)
                if (nb.isPrivate) Box(Modifier.padding(start = 6.dp)) { IcoLock(Sg.ink, state.isLocked(nb), 12.dp) }
            }
            Txt("${pages.toString().padStart(2, '0')} page${if (pages == 1) "" else "s"} · ${dotDate(nb.updatedAt)}", size = 11.sp, color = Sg.mute, maxLines = 1)
        }
    }
}

/** What follows the pointer while a book is dragged off the shelf. */
@Composable
fun BookGhost(nb: NotebookEntity, modifier: Modifier) {
    Row(
        modifier.width(220.dp).height(48.dp).hardShadow(4.dp).background(Sg.bg).border(2.dp, Sg.acc),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(10.dp).fillMaxHeight().background(parseHex(nb.colour) ?: Sg.mute))
        Txt("${nb.code}  ${nb.name}", Modifier.padding(horizontal = 10.dp), weight = FontWeight.Bold, size = 13.sp, maxLines = 1)
    }
}
