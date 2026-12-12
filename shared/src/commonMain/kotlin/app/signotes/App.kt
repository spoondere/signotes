package app.signotes

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import app.signotes.ui.LocalCompact
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import app.signotes.data.View
import app.signotes.map.MapData
import app.signotes.model.PageIds
import app.signotes.state.AppGraph
import app.signotes.ui.ExportDialog
import app.signotes.ui.ImportResultDialog
import app.signotes.ui.LandingScreen
import app.signotes.ui.LockDialog
import app.signotes.ui.LibraryData
import app.signotes.ui.MapScreen
import app.signotes.ui.OpenScreen
import app.signotes.ui.PageScreen
import app.signotes.ui.SettingsDialog
import app.signotes.ui.UpdateDialog
import app.signotes.ui.Sg
import app.signotes.ui.SignotesTheme

/**
 * Root of the shared UI, used by Android, iOS and desktop.
 * [backHandler] lets a platform wire its system back gesture (Android) into the app.
 */
@Composable
fun App(
    backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit = { _, _ -> },
) {
    val state = remember { AppGraph.state }
    val notebooks by state.notebooks.collectAsState()
    val pages by state.pages.collectAsState()
    val groups by state.groups.collectAsState()
    val folders by state.folders.collectAsState()
    val links by state.links.collectAsState()
    val data = remember(notebooks, pages) { LibraryData(notebooks, pages, PageIds.compute(pages, notebooks)) }
    // Shelved notebooks (and their pages and groups) are off the map and the tree.
    val foreign = state.foreignPages
    val md = remember(data, groups, folders, links, foreign) {
        val shelved = notebooks.filter { it.shelved }.map { it.id }.toSet()
        MapData(
            notebooks.filter { !it.shelved }, pages.filter { it.notebookId !in shelved },
            groups.filter { it.notebookId !in shelved }, folders, links, data.ids, foreign,
        )
    }

    androidx.compose.runtime.LaunchedEffect(state.prefs.penPrediction) { app.signotes.platform.PenPredictor.setEnabled(state.prefs.penPrediction) }
    SignotesTheme {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Sg.bg).safeDrawingPadding()
                // Any touch postpones the idle auto-lock. Observes only; nothing is consumed.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            state.touch(e.changes.any { it.pressed })
                        }
                    }
                },
        ) {
          CompositionLocalProvider(LocalCompact provides (maxWidth < 600.dp)) {
            val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            // Moving between views is a zoom: deeper views (landing → map → page) grow in from the
            // middle, or from the tile that was tapped; going back shrinks them away again.
            AnimatedContent(
                targetState = state.view,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = spec@{
                    // E-ink: switch views at once (every animation frame is a panel refresh).
                    if (state.prefs.eInk) return@spec androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                    val deeper = depth(targetState) > depth(initialState)
                    val pageId = state.prefs.activePageId
                    val from = state.zoomFrom?.takeIf { it.first == pageId }?.second
                    val tileOrigin = from?.let { TransformOrigin((it.x / rootW).coerceIn(0f, 1f), (it.y / rootH).coerceIn(0f, 1f)) }
                    val toPage = targetState == View.Page && tileOrigin != null
                    val fromPage = initialState == View.Page && tileOrigin != null
                    val speed = tween<Float>(320, easing = FastOutSlowInEasing)
                    val fade = tween<Float>(220)
                    if (deeper) {
                        (scaleIn(speed, initialScale = if (toPage) 0.15f else 0.9f, transformOrigin = if (toPage) tileOrigin!! else TransformOrigin.Center) + fadeIn(fade)) togetherWith
                            (scaleOut(speed, targetScale = 1.1f) + fadeOut(fade))
                    } else {
                        (scaleIn(speed, initialScale = 1.1f) + fadeIn(fade)) togetherWith
                            (scaleOut(speed, targetScale = if (fromPage) 0.15f else 0.9f, transformOrigin = if (fromPage) tileOrigin!! else TransformOrigin.Center) + fadeOut(fade))
                    }
                },
                label = "view",
            ) { v ->
                when (v) {
                    View.Landing -> LandingScreen(state, data, md)
                    View.Open -> OpenScreen(state, data)
                    View.Library -> MapScreen(state, data, md)
                    View.Page -> {
                        val id = state.prefs.activePageId
                        if (id != null) PageScreen(state, data, id) else MapScreen(state, data, md)
                    }
                }
            }
            if (state.settingsOpen) SettingsDialog(state) { state.settingsOpen = false }
            if (state.updates.showDialog) UpdateDialog(state)
            state.exportRequest?.let { ExportDialog(state, data, it) }
            state.importMessage?.let { ImportResultDialog(state, it) }
            state.lockDialog?.let { LockDialog(state, it) }
            app.signotes.ui.ConstellationPromptDialog(state)
            if (state.quickSwitcher) app.signotes.ui.QuickSwitcher(state) { state.quickSwitcher = false }
            app.signotes.ui.ClearPrivateDialog(state)
            app.signotes.ui.ImportPasswordDialog(state)
            state.busyMessage?.let { msg ->
                androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
                    app.signotes.platform.PenBlock()
                    app.signotes.ui.Txt(
                        msg,
                        Modifier.background(app.signotes.ui.Sg.bg).border(1.5.dp, app.signotes.ui.Sg.ink).padding(24.dp),
                        weight = androidx.compose.ui.text.font.FontWeight.Bold,
                    )
                }
            }
            state.constellationMessage?.let { msg ->
                app.signotes.ui.SgDialog("Constellations", { state.constellationMessage = null }, width = 420.dp) {
                    app.signotes.ui.Txt(msg)
                    androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                        app.signotes.ui.SqButton("Done", { state.constellationMessage = null }, selected = true)
                    }
                }
            }
          }
        }
        // System back: page → map; inside a notebook → library; map → landing.
        backHandler(state.view != View.Landing) { state.navBack() }
    }
}

/** How deep a view sits: landing, then map or list, then a page. Transitions zoom in going deeper. */
private fun depth(v: View): Int = when (v) {
    View.Landing -> 0
    View.Open, View.Library -> 1
    View.Page -> 2
}
