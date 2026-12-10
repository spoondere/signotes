package app.signotes.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.animation.core.animate
import app.signotes.platform.Platform
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.signotes.data.View
import app.signotes.map.MapData
import app.signotes.state.AppState
import kotlinx.coroutines.launch

/**
 * Landing page, from the LANDING view sketch: mark, title, tagline, and three square cards.
 * Behind it, the current map, blurred. Swiping up (or pressing Map) lifts the landing away.
 * Shown only on first launch or when the Signotes button is pressed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LandingScreen(state: AppState, data: LibraryData, md: MapData) {
    var changelog by remember { mutableStateOf(false) }
    var newMenu by remember { mutableStateOf(false) }
    var creatingNb by remember { mutableStateOf(false) }
    var creatingConstellation by remember { mutableStateOf(false) }
    var catalogue by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var drag by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Sg.bg)) {
        val fullH = constraints.maxHeight.toFloat()
        // Read the size here: inside the Column below, the BoxWithConstraints scope is not available implicitly.
        val boxW = maxWidth
        val boxH = maxHeight

        // Leaving for the map: the screen zooms in (handled by the app's view transition).
        fun reveal() {
            scope.launch {
                if (drag != 0f) animate(drag, 0f, animationSpec = tween(160)) { v, _ -> drag = v }
                state.go(View.Library)
            }
        }

        // Cards zoom in one after another when the landing appears.
        val enter = remember { Animatable(0f) }
        LaunchedEffect(Unit) { enter.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }
        fun Modifier.zoomIn(i: Int): Modifier = graphicsLayer {
            val t = ((enter.value - i * 0.12f) / 0.76f).coerceIn(0f, 1f)
            scaleX = 0.82f + 0.18f * t
            scaleY = 0.82f + 0.18f * t
            alpha = t
        }

        // The current map behind, blurred (Modifier.blur needs Android 12+; older devices show it unblurred under the wash).
        MapView(
            map = state.map, data = md, scene = state.prefs.openNotebookId?.takeIf { md.nbById.containsKey(it) },
            compactPages = state.prefs.compactPages, showLinks = state.prefs.showLinks, actions = null, drift = state.prefs.mapDrift,
            modifier = Modifier.fillMaxSize().dots().blur(7.dp),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    if (state.prefs.darkMode) listOf(Color(0x99000000), Color(0x80121212), Color(0xE6121212))
                    else listOf(Color(0x8C8C8C8C), Color(0x66C8C8C8), Color(0xD9FAFAFA)),
                ),
            ),
        )

        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = drag
                    alpha = 1f - (-drag / fullH).coerceIn(0f, 0.8f)
                }
                .background(Color.Transparent)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (drag < -140f) reveal()
                            else scope.launch { animate(drag, 0f, animationSpec = tween(200)) { v, _ -> drag = v } }
                        },
                        onVerticalDrag = { change, dy ->
                            change.consume()
                            drag = (drag + dy).coerceAtMost(0f)
                        },
                    )
                }
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LogoMark(78.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Txt("Signotes", size = 40.sp, weight = FontWeight.Medium)
                    Txt("get it all out of your head.", size = 14.sp)
                }
            }

            val gap = 18.dp
            val wide = boxW > 680.dp
            val nbCount = data.notebooks.size
            val pgCount = data.pages.size
            val newSub = data.notebook(state.prefs.newPagesNotebookId)?.let { "Create a new page in ${it.name}" } ?: "Create a new loose page"
            val mapSub = "$nbCount notebook${if (nbCount == 1) "" else "s"} | $pgCount page${if (pgCount == 1) "" else "s"}"
            val activeLine = state.active.let { "${it.code} · ${it.name}" }

            if (wide) {
                // Desktop windows can be very large: the cards stay a comfortable size with margins around them.
                val desktop = Platform.name == "Desktop"
                val usableW = if (desktop) boxW * 0.72f else boxW - 48.dp
                val maxSide = if (desktop) 280.dp else 420.dp
                val side: Dp = min(min((usableW - gap * 2) / 3, boxH - 300.dp), maxSide).coerceAtLeast(160.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    BigCard("New", newSub, Modifier.size(side).zoomIn(0), { state.newPage(state.prefs.newPagesNotebookId) }, titleSize = (side.value * 0.17f).coerceIn(30f, 46f), onLongClick = { newMenu = true }) {
                        IcoPlusBig(Color(0xFF7A7A7A), side * 0.2f)
                    }
                    BigCard("Open", "Open a previous page", Modifier.size(side).zoomIn(1), { state.go(View.Open) }, titleSize = (side.value * 0.17f).coerceIn(30f, 46f)) {
                        IcoGridSquares(Color(0xFF7A7A7A), side * 0.22f)
                    }
                    BigCard("Map", mapSub, Modifier.size(side).zoomIn(2), { reveal() }, titleSize = (side.value * 0.17f).coerceIn(30f, 46f), onLongClick = { catalogue = true }, heading = activeLine, topGlyph = { MapGlyph(Modifier.align(Alignment.TopEnd).width(side * 0.72f).height(side * 0.58f)) })
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    val m = Modifier.fillMaxWidth().height(124.dp)
                    BigCard("New", newSub, m.zoomIn(0), { state.newPage(state.prefs.newPagesNotebookId) }, onLongClick = { newMenu = true }) { IcoPlusBig(Color(0xFF7A7A7A), 26.dp) }
                    BigCard("Open", "Open a previous page", m.zoomIn(1), { state.go(View.Open) }) { IcoGridSquares(Color(0xFF7A7A7A), 26.dp) }
                    BigCard("Map", mapSub, m.zoomIn(2), { reveal() }, onLongClick = { catalogue = true }, heading = activeLine, topGlyph = { MapGlyph(Modifier.align(Alignment.TopEnd).width(130.dp).height(86.dp)) })
                }
            }

            // Wraps onto two lines on a phone.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt("New pages go into", Modifier.align(Alignment.CenterVertically), size = 13.sp, color = Sg.mute)
                ConstellationPicker(state)
                NotebookPicker(state.prefs.newPagesNotebookId, data.notebooks, { id -> state.updatePrefs { it.copy(newPagesNotebookId = id) } }, looseLabel = "XX · Loose pages")
                SqButton("Settings", { state.settingsOpen = true })
            }
            Txt("↑  Swipe up for the map", Modifier.clickable { reveal() }.padding(6.dp), size = 12.sp, color = Sg.mute)
        }

        // Footer: the version on this device; tap for the changelog.
        Txt(
            "${app.signotes.AppInfo.NAME} ${app.signotes.AppInfo.VERSION} · Changelog",
            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).clickable { changelog = true }.padding(horizontal = 10.dp, vertical = 6.dp),
            size = 11.sp, color = Sg.mute,
        )
    }

    if (changelog) ChangelogDialog { changelog = false }

    // Long-press New: page, notebook or constellation.
    if (newMenu) {
        SgDialog("New", { newMenu = false }, width = 360.dp) {
            Column(Modifier.border(Sg.border, Sg.soft)) {
                MenuRow(data.notebook(state.prefs.newPagesNotebookId)?.let { "Page in ${it.code} · ${it.name}" } ?: "Loose page") {
                    newMenu = false; state.newPage(state.prefs.newPagesNotebookId)
                }
                MenuRow("Notebook…") { newMenu = false; creatingNb = true }
                MenuRow("Constellation…") { newMenu = false; creatingConstellation = true }
            }
            Txt("In ${state.active.code} · ${state.active.name}", size = 12.sp, color = Sg.mute)
        }
    }
    if (creatingNb) {
        NotebookDialog(
            existing = null,
            notebooks = md.notebooks,
            folders = md.folders,
            onSave = { name, code, sub, desc, colour, folderId, newFolder, priv ->
                state.saveNotebook(null, name, code, sub, desc, colour, folderId, newFolder, priv)
            },
            onDelete = {},
            onDismiss = { creatingNb = false },
        )
    }
    if (creatingConstellation) ConstellationDialog(state, null) { creatingConstellation = false }
    // Long-press Map: the constellation catalogue.
    if (catalogue) ConstellationCatalogue(state, onOpen = { catalogue = false }, onDismiss = { catalogue = false })
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BigCard(
    title: String,
    subtitle: String,
    modifier: Modifier,
    onClick: () -> Unit,
    titleSize: Float = 46f,
    topGlyph: (@Composable BoxScope.() -> Unit)? = null,
    /** Long-press (or right-click) action. */
    onLongClick: (() -> Unit)? = null,
    /** A bold line between the title and the subtitle (the Map card's active constellation). */
    heading: String? = null,
    icon: (@Composable () -> Unit)? = null,
) {
    val click = if (onLongClick != null) Modifier.onRightClick { onLongClick() }.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    else Modifier.clickable(onClick = onClick)
    Box(modifier.background(Sg.bg).border(2.dp, Sg.ink).then(click).padding(22.dp)) {
        topGlyph?.invoke(this)
        Column(Modifier.align(Alignment.BottomStart)) {
            if (icon != null) {
                icon()
                Box(Modifier.height(8.dp))
            }
            Txt(title, size = titleSize.sp, weight = FontWeight.Bold)
            heading?.let { Txt(it, size = 14.sp, weight = FontWeight.Bold, maxLines = 1) }
            Txt(subtitle, size = 13.sp, color = Sg.sub, maxLines = 2)
        }
    }
}

/** Every version, newest first, with what changed. The version on this device is marked. */
@Composable
private fun ChangelogDialog(onDismiss: () -> Unit) {
    SgDialog("Changelog", onDismiss, width = 560.dp) {
        Txt("This device: ${app.signotes.AppInfo.NAME} ${app.signotes.AppInfo.VERSION} · ${app.signotes.AppInfo.COPYRIGHT} · ${app.signotes.AppInfo.LICENSE}", size = 12.sp, color = Sg.mute)
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val all = app.signotes.Changelog.entries.map { it to false } + app.signotes.Changelog.devBuilds.map { it to true }
            all.forEachIndexed { i, (e, dev) ->
                if (dev && (i == 0 || !all[i - 1].second)) {
                    Txt("Before 1.0: development builds", Modifier.padding(top = 8.dp), size = 12.sp, weight = FontWeight.Bold, color = Sg.mute)
                }
                val current = !dev && e.version == app.signotes.AppInfo.VERSION
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Txt(
                            if (dev) "dev ${e.version}" else e.version,
                            Modifier.then(if (current) Modifier.background(Sg.acc) else Modifier.border(1.dp, Sg.ink)).padding(horizontal = 6.dp, vertical = 2.dp),
                            size = 12.sp, weight = FontWeight.Bold, color = if (current) Color.White else Sg.ink,
                        )
                        Txt(e.title, Modifier.weight(1f), size = 13.sp, weight = FontWeight.Bold, maxLines = 1)
                        Txt(e.date, size = 11.sp, color = Sg.mute)
                    }
                    e.changes.forEach { c -> Txt("·  $c", Modifier.padding(start = 4.dp), size = 12.sp, color = Sg.sub) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { SqButton("Done", onDismiss, selected = true) }
    }
}
