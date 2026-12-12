package app.signotes

/**
 * What changed in each version, newest first. Shown from the version footer on the landing page,
 * so the build on a device can be matched to its changes. Add an entry with every version bump
 * in [AppInfo]; docs/DEVELOPMENT.md keeps the technical notes.
 * Public versions go in [entries]; [devBuilds] is the history before 1.0.0.
 */
object Changelog {
    class Entry(val version: String, val date: String, val title: String, val changes: List<String>)

    /** Public releases. */
    val entries: List<Entry> = listOf(
        Entry("1.1.0", "11 Dec 2026", "In-app updates and a UI pass", listOf(
            "Page: the tool panel stays closed until you tap the active tool again, and hides when you start writing.",
            "Phones and tablets: undo and redo sit at the top of the page, away from your palm; zoom − / % / + at the top right.",
            "Long-press (or right-click) Clear for Clear page or Delete page; the separate Delete button is gone.",
            "Desktop: drag with the right (or middle) mouse button to pan the page, in any tool.",
            "Map: Link to… on a page's long-press menu, then tap the other page. Or drag from a page tile's edge to another tile to link them; the middle still moves the tile.",
            "Map: Declutter deletes empty untitled pages on the map on screen; long-press it to look inside every notebook too.",
            "Map: link lines stop at the tile edges instead of running underneath, and turning Links off hides ghost tiles too.",
            "New notebook: tapping outside the dialog with a name typed creates the notebook instead of losing it.",
            "Landing: long-press New or Map and the card flips over. New offers page, notebook or constellation; Map shows your constellations, then More… for the full list. Tap outside the card to turn it back.",
            "Settings are grouped into sections you open and close.",
            "Desktop: borderless full screen with F11 or Settings → Display.",
            "Signotes checks GitHub once a day for a newer release; turn this off in Settings → Updates.",
            "When there is one, \"Update to …\" shows at the foot of the landing page, with the release notes.",
            "Android: downloads the APK, checks its SHA-256 and opens Android's installer. Allow \"Install unknown apps\" for Signotes the first time.",
            "Desktop: opens the new installer download in your browser.",
            "Skip a version you don't want; Settings → Updates has Check now.",
        )),
        Entry("1.0.0", "10 Dec 2026", "First public release", listOf(
            "Handwriting-first notes on infinite pages: pen, pencil, marker, highlighter, fill and eraser, text boxes and images.",
            "A map of your notes: notebooks, groups, folders, loose pages and links, plus tree view, search and a shelf.",
            "Constellations: separate maps for separate parts of your life.",
            "Handwriting recognition on the device: search your writing or turn it into text.",
            "Private pages, notebooks and constellations, encrypted with one master password.",
            "OneDrive sync between devices; export to PDF, PNG, Markdown and password-protected backups.",
            "Pen tablets: palm rejection, low-latency ink, Boox hardware pen and an e-ink display mode.",
            "Android tablets and phones; Windows, macOS and Linux desktop.",
            "Open source under the Apache License 2.0.",
        )),
    )

    /** Development builds before the first public release (their own numbering, 1.1.0–1.6.4). */
    val devBuilds: List<Entry> = listOf(
        Entry("1.6.4", "10 Dec 2026", "Toolbar polish", listOf(
            "Eraser is its own tool on the toolbar (E), no longer inside Draw.",
            "Quick colours (first three of the swatch group) and S / M / L sizes on the toolbar for Draw and Eraser.",
            "Opening the tool panel keeps the page's zoom; the covered part scrolls sideways.",
        )),
        Entry("1.6.3", "10 Dec 2026", "Version footer", listOf(
            "Version number at the foot of the landing page; tap it for this changelog.",
        )),
        Entry("1.6.2", "10 Dec 2026", "Boox pen, working", listOf(
            "Onyx pen SDK 1.5.5: pen events now arrive on current Boox firmware.",
            "Falls back from the window to an overlay drawing surface if the pen gets no events.",
        )),
        Entry("1.6.1", "10 Dec 2026", "Boox pen safety net", listOf(
            "Strokes are collected from both of the SDK's point streams.",
            "Backup recording: a stroke the Boox layer misses is saved anyway; two misses switch the layer off.",
            "Status box under Settings → Boox pen.",
        )),
        Entry("1.6.0", "9 Dec 2026", "Boox hardware pen (milestone 13)", listOf(
            "On Boox tablets the e-ink display draws pen, pencil and marker strokes as you write.",
            "Settings → Input → Boox pen. Pauses in menus and dialogs; other tools unchanged.",
        )),
        Entry("1.5.1", "9 Dec 2026", "E-ink polish", listOf(
            "Settings → E-ink display: stronger contrast, black tile outlines, no view animations.",
            "Settings → Pen prediction switch.",
            "Sync waits for 10 s without input, so it never runs between strokes.",
            "Status square turns white only while syncing.",
        )),
        Entry("1.5.0", "8 Dec 2026", "Private content (milestone 12)", listOf(
            "Images in private pages are encrypted.",
            "Signotes files with private pages are password-protected; any other file can be too.",
        )),
        Entry("1.4.0", "8 Dec 2026", "Constellations, round 2", listOf(
            "Private constellations, Make not private, Clear private settings inside….",
            "Links into other constellations show as ghost tiles.",
            "Page IDs leaving the app carry the constellation code (WORK·CW-…); tap the page ID to copy it.",
            "Export and import whole constellations, or every constellation.",
        )),
        Entry("1.3.3", "8 Dec 2026", "Desktop input and shortcuts", listOf(
            "Middle-drag pans the map, page, tree and lists.",
            "Ctrl+B / I / U, Ctrl+Shift+X and Ctrl+] / [ format text; formatting applies to the selection on desktop.",
            "Tool letters B, W, V, P, T; Settings → Keyboard shortcuts….",
            "Save and sync status is one coloured square.",
        )),
        Entry("1.3.2", "8 Dec 2026", "Text, zoom, paper", listOf(
            "Formatting applies to selected text; typing no longer stops when sync runs.",
            "Zoom buttons and zoom out to 50%.",
            "Pixel grid paper; spacing and line thickness per page.",
        )),
        Entry("1.3.1", "7 Dec 2026", "New constellation from the landing page", listOf(
            "Long-press New: page, notebook or constellation. Long-press Map: the constellation catalogue.",
        )),
        Entry("1.3.0", "7 Dec 2026", "Constellations (milestone 11)", listOf(
            "Separate maps with their own databases, map tabs, Move to constellation, Ctrl+K switcher.",
        )),
        Entry("1.2.5", "7 Dec 2026", "Menu sizes", listOf("Desktop context menus no longer fill the screen.")),
        Entry("1.2.4", "7 Dec 2026", "Mouse selection", listOf("Desktop: click selects a tile, double-click opens, hold to drag.")),
        Entry("1.2.3", "6 Dec 2026", "Tile colours", listOf("Page tiles white at 90%, notebook tiles #1F1D07.")),
        Entry("1.2.2", "6 Dec 2026", "Canvas colour", listOf("Map and tree background #F5F5F0.")),
        Entry("1.2.1", "6 Dec 2026", "Notebook tiles", listOf("White-on-black notebook tiles; desktop right-click fixed.")),
        Entry("1.2.0", "6 Dec 2026", "Map polish", listOf("Tile morph, smooth wheel zoom, notebook badge animation.")),
        Entry("1.1.0", "5 Dec 2026", "Look and feel", listOf("Dark mode, view transitions, square tiles, map drift.")),
    )
}
