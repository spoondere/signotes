package app.signotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.data.NotebookEntity
import app.signotes.data.PageEntity
import app.signotes.data.View
import app.signotes.model.dotDate
import app.signotes.model.dotDateTime
import app.signotes.state.AppState

/** Data the list screens share. */
class LibraryData(
    val notebooks: List<NotebookEntity>,
    val pages: List<PageEntity>,
    val ids: Map<String, String>,
) {
    val byNotebook: Map<String?, List<PageEntity>> = pages.groupBy { p -> p.notebookId?.takeIf { id -> notebooks.any { it.id == id } } }
    val pageById: Map<String, PageEntity> = pages.associateBy { it.id }
    fun pagesIn(nbId: String?): List<PageEntity> = byNotebook[nbId].orEmpty().sortedBy { ids[it.id] ?: "" }
    fun notebook(id: String?): NotebookEntity? = notebooks.firstOrNull { it.id == id }
}

/** "Open": pages you edited last, newest first. */
@Composable
fun OpenScreen(state: AppState, data: LibraryData) {
    val recent = data.pages.sortedByDescending { it.updatedAt }
    Column(Modifier.fillMaxSize().background(Sg.bg)) {
        TopBar(state, data.pageById)
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyColumn(Modifier.weight(1f).fillMaxWidth().middleDragScroll(listState), state = listState, contentPadding = PaddingValues(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item { Txt("Recent pages", Modifier.widthIn(max = 900.dp).fillMaxWidth().padding(bottom = 10.dp), weight = FontWeight.Bold, size = 20.sp) }
            if (recent.isEmpty()) item { Txt("Nothing edited yet.", color = Sg.mute) }
            items(recent, key = { it.id }) { p ->
                val nb = data.notebook(p.notebookId)
                Row(
                    Modifier.widthIn(max = 900.dp).fillMaxWidth().clickable { state.openPage(p.id) }.bottomRule(Sg.soft, 1.dp).padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).background(parseHex(nb?.colour ?: "#0A0A0A") ?: Sg.mute).border(1.dp, Sg.ink))
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt(p.title.ifBlank { "Untitled" }, Modifier.weight(1f, fill = false), weight = FontWeight.Bold, maxLines = 1)
                            if (state.isPrivate(p)) Box(Modifier.padding(start = 8.dp)) { IcoLock(Sg.ink, state.isLocked(p)) }
                        }
                        Txt("${data.ids[p.id] ?: ""} · ${nb?.name ?: "Loose page"}", size = 12.sp, color = Sg.mute, maxLines = 1)
                    }
                    Txt("edited ${dotDateTime(p.updatedAt)}", size = 12.sp, color = Sg.mute)
                }
            }
        }
    }
}
