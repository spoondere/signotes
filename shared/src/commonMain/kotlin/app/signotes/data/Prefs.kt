package app.signotes.data

import app.signotes.platform.Platform
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Screens the app can reopen on. */
@Serializable
enum class View { Landing, Open, Library, Page }

/**
 * App state and tool settings (the architecture doc puts these in DataStore; one small JSON file
 * does the same job on every platform). Saved on every change, read once at start.
 */
@Serializable
data class Prefs(
    val firstLaunchDone: Boolean = false,
    /** The view to reopen. The landing page shows only on first launch or via the Signotes button. */
    val lastView: View = View.Landing,
    /** The view behind the open page (Library or Open), used by the back arrow. */
    val homeView: View = View.Library,
    val tabs: List<String> = emptyList(),
    val activePageId: String? = null,
    /** Notebook that New pages go into from the landing page; null = loose. */
    val newPagesNotebookId: String? = null,
    /** The notebook the map is inside (notebook view); null = the whole library. */
    val openNotebookId: String? = null,
    /** Map shows the tree outline instead of the canvas. */
    val mapTree: Boolean = false,
    /** Page tiles collapse to a colour square and title. */
    val compactPages: Boolean = false,
    /** Draw link lines on the map. */
    val showLinks: Boolean = true,
    /** Expanded rows in the tree (notebook ids, "loose", "g:<group id>"). */
    val treeOpen: List<String> = emptyList(),
    val stylusOnly: Boolean = false,
    val pressure: Boolean = true,
    val tool: Int = 0,
    val colors: Map<Int, Int> = emptyMap(),
    val widths: Map<Int, Float> = emptyMap(),
    /** Old single swatch list (milestone 1); folded into [swatchGroups] on first use. */
    val swatches: List<Int> = app.signotes.model.InkDefaults.swatches,
    /** Named groups of up to 12 colours; the active one shows in the tool panel. */
    val swatchGroups: List<SwatchGroup> = emptyList(),
    val activeSwatchGroup: Int = 0,
    /** Lasso shape: box, free or poly. */
    val lassoMode: String = "free",
    /** Size for new text boxes, in page units. */
    val textSize: Float = 26f,
    /** Handwriting recognition: on/off and the language of the model (a BCP-47 tag ML Kit knows). */
    val inkRecognition: Boolean = true,
    val inkLang: String = "en-US",
    /** The shelf pane on the left of the map is open. */
    val shelfOpen: Boolean = false,
    /** Map search on the shelf: false = notebook names only; true = everything in shelved notebooks. */
    val shelfSearchAll: Boolean = false,
    /** With a pen in use, fingers and palms don't draw (they still scroll). */
    val palmRejection: Boolean = true,
    /** Android 10+: draw the newest bit of a pen or marker stroke straight to the screen (front-buffered). */
    val lowLatencyInk: Boolean = true,
    /** Pen prediction (Android): a short predicted tail on the live stroke. Off for e-ink, where it smears. */
    val penPrediction: Boolean = true,
    /** Boox hardware pen (milestone 13): the e-ink firmware draws pen, pencil and marker strokes as you write. */
    val booxPen: Boolean = true,
    /**
     * E-ink display: stronger contrast (darker greys, black tile outlines, an opaque white canvas) and
     * no fades or slides between views, so the panel refreshes less and ghosts less.
     */
    val eInk: Boolean = false,
    /** Appearance: dark chrome (pages stay white). Light by default. */
    val darkMode: Boolean = false,
    /** Map: tiles float gently in place (on) or stay still (off). */
    val mapDrift: Boolean = false,
    /** Pen tool: turn writing into text automatically after a short pause. */
    val autoConvert: Boolean = false,
    /** Master password and lock settings; null until a master password is set. */
    val lock: LockSettings? = null,
    /** Formatting for new text boxes. */
    val textFont: String = "mono",
    val textBold: Boolean = false,
    val textItalic: Boolean = false,
    val textUnderline: Boolean = false,
    val textStrike: Boolean = false,
    val defaultPaper: String = "dots",
    /** Highlighter: its own swatches (up to 12), opacity 0.1–0.9, and whether overlapping strokes build up. */
    val highlighterSwatches: List<Int> = app.signotes.model.InkDefaults.highlighterSwatches,
    val highlighterOpacity: Float = app.signotes.model.InkDefaults.HIGHLIGHTER_ALPHA,
    val highlighterOverlap: Boolean = true,
    /** Desktop: the window's last size and place (dp), so it reopens where it was. */
    val window: WindowPrefs? = null,
    /** Constellations: the one on screen, the ones open as map tabs (in order), and each one's map scene ("" = whole map). */
    val activeConstellation: String = MAIN_CONSTELLATION,
    val loadedConstellations: List<String> = listOf(MAIN_CONSTELLATION),
    val constellationScenes: Map<String, String> = emptyMap(),
    /** Which constellation each open page tab belongs to, and its title as last seen (for greyed tabs). */
    val tabOwners: Map<String, String> = emptyMap(),
    val tabTitles: Map<String, String> = emptyMap(),
    /** Constellations whose private pages' older plain images were encrypted on this device (once, after unlock). */
    val imagesSealed: List<String> = emptyList(),
    /** Updates: check GitHub once a day, when it last checked, and a version the user chose to skip. */
    val updateCheck: Boolean = true,
    val lastUpdateCheck: Long = 0L,
    val skippedVersion: String = "",
)

/** Desktop window placement, in dp. */
@Serializable
data class WindowPrefs(
    val x: Float = 0f,
    val y: Float = 0f,
    val w: Float = 1280f,
    val h: Float = 860f,
    val maximized: Boolean = false,
)

/**
 * Master password: PBKDF2-HMAC-SHA256 of the password gives key D. [verifier] = SHA-256(D) checks the
 * password; [wrappedKey] = AES-GCM(D, master key K). K encrypts private pages. [bioBlob] is K wrapped
 * by the device's biometric-gated key (null = fingerprint unlock off).
 */
@Serializable
data class LockSettings(
    val salt: String,
    val iterations: Int,
    val verifier: String,
    val wrappedKey: String = "",
    val bioBlob: String? = null,
    /** Lock after this many idle minutes; 0 = never. */
    val autoLockMinutes: Int = 5,
    /** Lock when the app has been in the background for more than 30 seconds. */
    val lockOnLeave: Boolean = true,
    /** SHA-256 of the master key, first 16 hex digits: tells devices whether they share a key. */
    val keyId: String = "",
    /** When the password was last set or changed, so sync keeps the newest. */
    val changedAt: Long = 0,
)

@Serializable
data class SwatchGroup(val name: String, val colors: List<Int>)

object PrefsStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val path get() = Platform.dataDir() + "/prefs.json"

    fun load(): Prefs = try {
        Platform.readBytes(path)?.decodeToString()?.let { json.decodeFromString(Prefs.serializer(), it) } ?: Prefs()
    } catch (_: Exception) {
        Prefs()
    }

    fun save(p: Prefs) {
        try {
            Platform.writeBytesAtomic(path, json.encodeToString(Prefs.serializer(), p).encodeToByteArray())
        } catch (_: Exception) {
            // Settings are not worth crashing over; the next change tries again.
        }
    }
}
