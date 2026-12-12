package app.signotes

import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.signotes.data.WindowPrefs
import app.signotes.state.AppGraph
import app.signotes.ui.Keys
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import java.awt.AWTEvent
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import java.awt.GraphicsEnvironment
import java.awt.Rectangle

fun main() = application {
    val state = AppGraph.state
    val saved = state.prefs.window
    val win = rememberWindowState(
        placement = if (saved?.maximized == true) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = saved?.takeIf { onSomeScreen(it) }?.let { WindowPosition(it.x.dp, it.y.dp) }
            ?: WindowPosition(Alignment.Center),
        size = DpSize((saved?.w ?: 1280f).dp, (saved?.h ?: 860f).dp),
    )
    var closing by remember { mutableStateOf(false) }
    // The window on screen, so full screen can cover the monitor it is on.
    val current = remember { arrayOfNulls<java.awt.Window>(1) }
    val full = state.fullscreen
    // Borderless full screen: a new undecorated window exactly over the monitor (Windows treats that as
    // full screen and hides the taskbar), instead of exclusive full screen. F11 or Settings toggles it.
    key(full) {
    val screen = remember {
        current[0]?.graphicsConfiguration?.bounds
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
    }
    val fullState = if (full) rememberWindowState(
        placement = WindowPlacement.Floating,
        position = WindowPosition(screen.x.dp, screen.y.dp),
        size = DpSize(screen.width.dp, screen.height.dp),
    ) else null
    Window(
        visible = !closing,
        onCloseRequest = {
            if (!closing) {
                // Remember where the window was, then (window hidden) save unsaved ink and sync every
                // constellation for up to 20 seconds before quitting.
                rememberPlacement(win)
                closing = true
                AppGraph.scope.launch {
                    state.flushAll()
                    if (state.syncReady) withTimeoutOrNull(20_000) { state.syncOnce(all = true) }
                    exitApplication()
                }
            }
        },
        title = "Signotes",
        icon = appIcon(),
        state = fullState ?: win,
        undecorated = full,
        resizable = !full,
        onPreviewKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.F11) {
                if (!full) rememberPlacement(win)
                state.fullscreen = !full
                true
            } else {
                Keys.handle(state, e)
            }
        },
    ) {
        current[0] = window
        window.minimumSize = Dimension(480, 560)
        // Mouse back / forward buttons (buttons 4 and 5): one level up, or back into the last page.
        DisposableEffect(Unit) {
            val listener = AWTEventListener { e ->
                if (e is MouseEvent && e.id == MouseEvent.MOUSE_PRESSED) {
                    when (e.button) {
                        4 -> SwingUtilities.invokeLater { state.navBack() }
                        5 -> SwingUtilities.invokeLater { state.navForward() }
                    }
                }
            }
            Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK)
            onDispose { Toolkit.getDefaultToolkit().removeAWTEventListener(listener) }
        }
        App()
    }
    }
}

/** Saves the floating size and place (not full screen), and whether it was maximised. */
private fun rememberPlacement(win: WindowState) {
    val state = AppGraph.state
    val old = state.prefs.window ?: WindowPrefs()
    val pos = win.position
    val next = when (win.placement) {
        WindowPlacement.Floating -> old.copy(
            x = if (pos is WindowPosition.Absolute) pos.x.value else old.x,
            y = if (pos is WindowPosition.Absolute) pos.y.value else old.y,
            w = win.size.width.value,
            h = win.size.height.value,
            maximized = false,
        )
        WindowPlacement.Maximized -> old.copy(maximized = true)
        WindowPlacement.Fullscreen -> old
    }
    if (state.fullscreen) return
    state.updatePrefs { it.copy(window = next) }
}

/** A saved place is only used if its top part is still on a connected screen. */
private fun onSomeScreen(w: WindowPrefs): Boolean = try {
    val title = Rectangle(w.x.toInt(), w.y.toInt(), w.w.toInt().coerceAtLeast(200), 40)
    GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { it.defaultConfiguration.bounds.intersects(title) }
} catch (_: Exception) {
    false
}

private var iconCache: Painter? = null

/** The window and taskbar icon, from desktopMain/resources. */
private fun appIcon(): Painter? = iconCache ?: try {
    val bytes = object {}.javaClass.getResourceAsStream("/signotes-icon.png")?.use { it.readBytes() } ?: return null
    BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()).also { iconCache = it }
} catch (_: Exception) {
    null
}
