package app.signotes.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.signotes.data.View
import app.signotes.state.AppState

/**
 * Keyboard shortcuts (desktop window; also any hardware keyboard the platform passes in).
 * [SHORTCUTS] is the list shown in Settings → Shortcuts; keep the two in step.
 * Cmd works in place of Ctrl on macOS.
 */
object Keys {
    /** True while a text field has the cursor, so letters and Ctrl+Z belong to the text. */
    var typing by mutableStateOf(false)
        internal set

    fun handle(state: AppState, e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        state.touch(pressed = true) // typing holds off sync too
        val ctrl = e.isCtrlPressed || e.isMetaPressed
        if (ctrl && !e.isAltPressed) {
            when (e.key) {
                Key.N -> { state.newPage(state.prefs.newPagesNotebookId); return true }
                Key.W -> { state.prefs.activePageId?.takeIf { state.view == View.Page }?.let { state.closeTab(it); return true } }
                Key.Tab -> { cycleTab(state, if (e.isShiftPressed) -1 else 1); return true }
                Key.M -> { state.go(View.Library); return true }
                Key.K -> { state.quickSwitcher = true; return true }
                Key.Comma -> if (!e.isShiftPressed) { state.settingsOpen = true; return true }
                else -> {}
            }
        }
        if (state.view == View.Page) state.pageKeys?.let { if (it(e, ctrl, typing)) return true }
        return false
    }

    private fun cycleTab(state: AppState, step: Int) {
        val tabs = state.prefs.tabs
        if (tabs.isEmpty()) return
        val i = tabs.indexOf(state.prefs.activePageId)
        val next = tabs[((if (i < 0) 0 else i + step) % tabs.size + tabs.size) % tabs.size]
        state.openPage(next)
    }
}

/** Page shortcuts, registered by the page screen: (event, ctrl held, a text field has the cursor) → handled. */
typealias PageKeys = (KeyEvent, Boolean, Boolean) -> Boolean

/** Marks a text field so [Keys.typing] follows its focus. */
fun Modifier.typingFocus(): Modifier = composed {
    var had by remember { mutableStateOf(false) }
    // A field that leaves the screen while it has the cursor doesn't report losing focus.
    DisposableEffect(Unit) { onDispose { if (had) Keys.typing = false } }
    onFocusChanged { f ->
        if (f.isFocused) { had = true; Keys.typing = true }
        else if (had) { had = false; Keys.typing = false }
    }
}

/** Every shortcut, by section, for Settings → Shortcuts. */
val SHORTCUTS: List<Pair<String, List<Pair<String, String>>>> = listOf(
    "Anywhere" to listOf(
        "Ctrl+N" to "New page",
        "Ctrl+W" to "Close the page tab",
        "Ctrl+Tab / Ctrl+Shift+Tab" to "Next / previous tab",
        "Ctrl+M" to "Map",
        "Ctrl+K" to "Switch constellation",
        "Ctrl+," to "Settings",
        "F11" to "Full screen (desktop)",
        "Middle-drag" to "Pan (map, tree, lists, page)",
    ),
    "Page: tools" to listOf(
        "B" to "Draw (press again for the pen)",
        "W" to "Lasso",
        "V" to "Select",
        "P" to "Hand",
        "T" to "Text (edits the selected text box)",
        "E" to "Eraser",
        "N / M / I / F" to "Pencil / marker / highlighter / fill",
        "D / L / S / H" to "Draw / lasso / select / hand (also)",
    ),
    "Page: editing" to listOf(
        "Ctrl+Z" to "Undo",
        "Ctrl+Y or Ctrl+Shift+Z" to "Redo",
        "Delete" to "Delete the selection",
        "Esc" to "Clear the selection, stop typing",
        "Ctrl+= / Ctrl+- / Ctrl+0" to "Zoom in / out / fit width",
        "Ctrl+wheel" to "Zoom",
    ),
    "Page: text" to listOf(
        "Ctrl+B" to "Bold",
        "Ctrl+I" to "Italic",
        "Ctrl+U" to "Underline",
        "Ctrl+Shift+X" to "Strikethrough",
        "Ctrl+] / Ctrl+[" to "Bigger / smaller text",
    ),
)
