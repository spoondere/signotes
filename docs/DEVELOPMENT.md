# Signotes: development notes

Everything for working on Signotes: how to build and release it, how the code is laid out, the milestone plan, and the technical notes for each milestone and version. The public overview is in [README.md](../README.md); user-facing changes are in the in-app changelog (`Changelog.kt`). The storage and sync design is in the project's *Signotes Database Architecture* document.

**Contents:** Build · Releasing · Project layout · Where data lives · Roadmap · Known limits · Versions pinned · Version notes (newest first) · Milestone notes (1–10)

## Build

> **Move the project out of OneDrive before building.** Gradle writes thousands of files to `build/` and `.gradle/`. OneDrive then tries to sync them and locks files mid-build. Copy `signotes-app` to an unsynced folder, e.g. `C:\dev\signotes-app`, and work there. Use Git, not OneDrive, to back up the source.

### Android (tablet)
1. Install the latest stable **Android Studio** (it includes JDK 17+ and the Android SDK).
2. **File › Open** the `signotes-app` folder, then wait for Gradle sync.
   - The first sync downloads Gradle 9.4.1 and every library.
   - If Studio offers to update the Android Gradle plugin, Kotlin or library versions, accept.
3. Pick the **androidApp** run configuration and a tablet (a real device, or an emulator with a stylus-capable tablet profile), then press **Run**.
4. If the build fails, the first error in the **Build** window is the one to fix.

### Desktop (Windows / macOS / Linux)
- **JDK:** Gradle's JDK must include `jpackage` (JDK 17 or newer; Android Studio's bundled JetBrains Runtime 21 works). In Android Studio: Settings → Build, Execution, Deployment → Build Tools → Gradle → Gradle JDK.
- **Run it:** `gradlew.bat :shared:run` (macOS/Linux: `./gradlew :shared:run`). In Android Studio you can also open the Gradle panel → shared → Tasks → compose desktop → run.
- **JDK for installers:** Android Studio's bundled runtime (`jbr`) can run the app but has no `jpackage`, so installers need a full JDK:
  1. Install Eclipse Temurin JDK 21 (adoptium.net, Windows x64 MSI).
  2. Add this line to `C:\Users\<you>\.gradle\gradle.properties` (create the file if it isn't there), using the folder the installer created, written with forward slashes:
     `signotes.packagingJdk=C:/Program Files/Eclipse Adoptium/jdk-21.0.x.y-hotspot`
- **Build a Windows installer:** `gradlew.bat :shared:packageMsi` (or `:shared:packageExe`). The WiX toolset is downloaded automatically the first time.
  - Output: `shared/build/compose/binaries/main/msi/Signotes-<version>.msi`.
  - It installs for the current user (no admin rights), adds a Start menu entry and a desktop shortcut, and lets you pick the folder.
  - The installer version comes from `AppInfo.VERSION`; keep `upgradeUuid` in `shared/build.gradle.kts` unchanged so a new installer replaces the old one.
- **macOS / Linux installers:** `./gradlew :shared:packageDmg` on a Mac, `./gradlew :shared:packageDeb` on Linux (each must be built on its own OS).
- **Data:** `%APPDATA%\Signotes` on Windows (database, pages, prefs, sync state).

### iOS (needs a Mac with Xcode)
1. In Xcode, create an **App** project named `iosApp` inside `signotes-app/iosApp/` (SwiftUI). Replace the generated Swift files with the two in `iosApp/iosApp/`.
2. In the target, go to **Build Phases**. Add a **Run Script** phase before *Compile Sources*:
   ```sh
   cd "$SRCROOT/.."
   ./gradlew :shared:embedAndSignAppleFrameworkForXcode
   ```
3. In **Build Settings**, set:
   - **Framework Search Paths:** `$(SRCROOT)/../shared/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)`
   - **Other Linker Flags:** `-framework Shared`
   - **User Script Sandboxing:** `No`
4. Build and run on an iPad.

(The Kotlin Multiplatform wizard in Android Studio or IntelliJ can generate this Xcode project for you instead.)

## Releasing (Android APK)

Pushing a version tag builds a signed APK and publishes it as a GitHub release (`.github/workflows/android-release.yml`).

1. **Bump the version** in `shared/src/commonMain/kotlin/app/signotes/AppInfo.kt` (the one place it's set; Android, desktop and the changelog read it). Keep `iosApp/Configuration/Config.xcconfig` in step by hand.
2. **Add a changelog entry** at the top of `Changelog.entries` (`shared/src/commonMain/kotlin/app/signotes/Changelog.kt`). It shows in the app (tap the version at the foot of the landing page) and becomes the release notes.
3. **Build a release locally first** (optional but saves a version number):
   ```powershell
   $env:SIGNOTES_KEYSTORE = "C:\path\to\signotes-release.jks"
   $env:SIGNOTES_KEY_ALIAS = "signotes"
   $env:SIGNOTES_KEYSTORE_PASSWORD = Read-Host "Keystore password" -MaskInput
   $env:SIGNOTES_KEY_PASSWORD = $env:SIGNOTES_KEYSTORE_PASSWORD
   .\gradlew.bat :androidApp:assembleRelease
   ```
4. **Tag and push:** `git tag v1.0.0 && git push origin v1.0.0`. The workflow stops if the tag doesn't match `AppInfo.VERSION`.

**Windows installer:** the same tag also runs `.github/workflows/desktop-release.yml` on a Windows machine: JDK 21, `:shared:packageMsi`, and `Signotes-<version>-windows-x64.msi` (plus a SHA-256 file) attached to the same release. It waits up to 20 minutes for the Android workflow to create the release, or creates it itself. The MSI isn't code-signed yet, so SmartScreen warns on first run.

**Repository secrets** (Settings → Secrets and variables → Actions): `SIGNOTES_KEYSTORE_BASE64` (the `.jks`, base64), `SIGNOTES_KEYSTORE_PASSWORD`, `SIGNOTES_KEY_ALIAS`, `SIGNOTES_KEY_PASSWORD`.

**The signing key:** create it once (`keytool -genkeypair -v -keystore signotes-release.jks -alias signotes -keyalg RSA -keysize 4096 -validity 10000`), keep it outside the project (`.gitignore` excludes `*.jks`) and back it up: updates must be signed with the same key. APKs signed with it don't install over Android Studio's debug builds; uninstall those first (sync or export your notes before).

## Project layout

```
shared/            all app code (Kotlin Multiplatform)
  commonMain/      UI (Compose), state, Room database, ink engine, ink file format
  androidMain/     file paths, database location, clock (Android)
  iosMain/         same for iOS + MainViewController for Swift
  desktopMain/     same for desktop + main() window
  composeResources/font/  Geist Mono (SIL OFL, see licenses/)
androidApp/        Android entry point (MainActivity)
iosApp/            Swift entry point (SwiftUI wrapper)
```

## Where data lives

- **Database** (`signotes.db`): folders, notebooks, groups, pages, links and chunks (schema v1). It is exported to `shared/schemas/`.
- **Ink:** `pages/<page-id>/chunk-NNN.ink`, one file per 1500-unit band. The binary format is the same on every platform (see `InkCodec.kt`; version 2 adds filled shapes and still reads version 1).
- **Text boxes and image placements:** `pages/<page-id>/objects.json`. Image files live in `assets/<sha256>.<ext>`.
- **Settings and last view:** `prefs.json`.
- **Folders:**
  - Android: app-private storage.
  - Windows: `%APPDATA%\Signotes`
  - macOS: `~/Library/Application Support/Signotes`
  - Linux: `~/.local/share/signotes`

## Roadmap (milestones)

| Milestone | Scope | Platform-specific work |
|---|---|---|
| **1 — Core** (done) | Structure, database, notebooks, pages, ink, autosave, tabs, landing, last-view restore | — |
| **2 — Map & Tree** (done) | Force-directed map (folders, notebook tiles, discrete zoom, compact pages, ghost tiles), tree view, drag to move, map search, long-press menu | — |
| **3 — Page tools** (done) | Lasso (box/free/polygon), select and recolour, text boxes, images, fill, swatch groups, two/three-finger undo/redo, links between pages | Image picker per platform |
| **4 — Private** (done) | Master password + biometric unlock, private pages and notebooks, encrypted ink | Android BiometricPrompt + Keystore · iOS Face ID/Touch ID + Keychain · Windows Hello / macOS Touch ID |
| **5 — Export / import** (done) | PDF (vector ink + text layer), PNG, Markdown, Signotes file | Share sheet / file save dialogs per platform |
| **6 — OneDrive sync** (done) | Delta sync of library.json, manifests, chunks and assets; conflict copies | MSAL Android / MSAL iOS / MSAL4J desktop, with Microsoft Graph |
| **7 — Handwriting** (done) | Ink → text and search | ML Kit Digital Ink on Android and iOS; desktop needs a separate choice (Windows Ink recognizer, or a cloud option) |
| **8 — Polish** (done, see "Still open") | Low-latency ink, palm rejection tuning, performance on 1000+ page libraries | Android front-buffered rendering (androidx.ink / graphics-core) · Apple Pencil hover and pressure · pen-tablet pressure on desktop |
| **9 — Phone layout** (done) | Compact layouts for phone screens: stacked header, tool panel as a bottom sheet, tabs in a menu, map and tree sized for one hand. Tablet layout stays the primary design | Window size classes on all platforms; iPhone and Android phones |
| **10 — Desktop** (done, see "Not yet") | Installers, icon, window placement, keyboard shortcuts, mouse panning | Windows MSI/EXE (WiX via jpackage) · macOS DMG · Linux DEB; pen pressure and recognition still open |
| **11 — Constellations** (done, 1.3.0 and 1.4.0) | Separate maps with their own databases, map tabs, moving between them, private constellations, links across them, whole-constellation export | — |
| **12 — Private content** (done, 1.5.0) | Encrypted images in private pages, password-protected Signotes files | iOS encryption (CryptoKit) still to come with the iPad build |
| **13 — Boox pen** (built, 1.6.0; needs testing on a Boox) | Hardware e-ink pen layer through the Onyx pen SDK | Tuning after field tests |

## Known limits

- **Apple Pencil:** pressure comes through Compose's pointer events on iPad. If a Compose version doesn't report it, strokes fall back to a medium width.
- **Desktop pen tablets:** they draw with the mouse at a fixed medium width. Pressure needs Windows Ink / macOS tablet events.
- **Ink loading:** every band of a page is loaded when it opens. Loading only the bands on screen comes with the performance work.

## Versions (pinned 5 Dec 2026)

Kotlin 2.4.21 · Compose Multiplatform 1.12.2 · AGP 9.2.1 · Gradle 9.4.1 · Room 3.0.3 · SQLite bundled 2.7.1 · KSP 2.3.12 · kotlinx.coroutines 1.11.0 · kotlinx.serialization 1.12.0 · compileSdk 37, minSdk 26, targetSdk 36.


---

# Version notes (newest first)

With every version bump in `AppInfo.kt`, add an entry at the top of `Changelog.entries` and a technical note here.

## Version 1.1.0: in-app updates

- `update/Updates.kt` reads `https://api.github.com/repos/spoondere/signotes/releases/latest` (public API, no token; 60 requests an hour per IP, so a check is at most once a day unless the user taps Check now). The tag (`v1.1.0`) is compared with `AppInfo.VERSION`; assets are picked by name: `*.apk` with `*.apk.sha256`, `*.msi` with `*.msi.sha256`, as the release workflows name them.
- `update/UpdateManager.kt` (held by `AppState.updates`): automatic check 10 s after start and hourly after that if the last check is over 24 h old (`Prefs.updateCheck`, `lastUpdateCheck`), Skip this version (`Prefs.skippedVersion`; a manual check still shows it), download with progress, SHA-256 check, install. Automatic checks fail quietly.
- `platform/AppUpdater` expect/actual. Android: writes the APK to `filesDir/updates/` (only the newest is kept), shares it through a FileProvider (`${applicationId}.updates`, `res/xml/update_paths.xml`) and opens the system installer with `ACTION_VIEW`. Needs `REQUEST_INSTALL_PACKAGES`; without "Install unknown apps" for Signotes it opens that setting and carries on when the app comes back to the front. Android itself refuses an APK not signed with the same key, so only release-signed builds update each other (a debug build from Android Studio will not take a release APK over it). Desktop: opens the MSI download in the browser. iOS: none.
- UI: orange "Update to X" next to the landing footer, `UpdateDialog` (notes, progress, Update / Later / Skip / Release page), Settings → Updates.
- **Google Play:** a Play build may not update itself and `REQUEST_INSTALL_PACKAGES` is restricted there. Before any Play release, split `github` and `play` product flavors and keep the updater, the permission and the FileProvider in `github` only (the `play` flavor would use Play In-App Updates or nothing).
- `versionCode` 1010000.
- **UI pass (field feedback), same version.**
  - Page: `paneOpen` starts false; `pick()` only toggles the pane when the active tool is tapped again; `InkCanvas(onInk)` fires on stroke, erase and Boox strokes and the page closes the pane.
  - Touch platforms (`Platform.name != "Desktop"`) and phone-width windows: undo/redo at the top left of the canvas, `ZoomControls` at the top right; `InkCanvas(zoomChip = false)` hides the old "150% ×" chip there.
  - Clear: `SqButton(onLongClick)` (new parameter; long-press and right-click, with a small corner mark) opens Clear page / Delete page.
  - Right-drag pan: moved to an Initial-pass `pointerInput` ahead of `onRightClick`, starting after touch slop, so nothing else takes the drag; the Main-pass branch only swallows the press.
  - Map linking: `MapState.linkFrom` (Link to… pick mode, banner with Cancel), `linkLine` / `linkHover` for an edge drag. Edge band = 16% of the tile's short side (at least 14 px on screen, at most 30%), only for page tiles drawn as tiles (`morph > 0.5`). `MapActions.link` → `linkPages` and turns Links on.
  - Declutter: `AppState.clutter(all, scene)` = no title, subheading or tags, no links, no saved chunks or `objects.json` (`Repository.hasContent`), not open with unsaved work. Confirmed before deleting (tombstones, so it syncs).
  - `NotebookDialog`: dismissing a new notebook with a name runs Create (validation errors keep it open).
  - Landing `BigCard(flipped, back)`: `rotationY` 0→180 (snaps on e-ink); the back is a black face with tiles.
  - Settings: `SettingsSection` (open sections kept in memory for the session); the section helpers no longer print their own headings.
  - Follow-ups: page header Delete button removed (Clear long-press, phone More menu); card backs use the front's colours, a tap outside flips back; Declutter treats "Untitled page" as untitled and checks inside the ink and objects files; link lines are trimmed to tile edges (`corner()`); with Links off `MapState.sync(ghosts = false)` drops ghost nodes and drawing and hit tests skip them.
  - Desktop full screen: `AppState.fullscreen`; `main.kt` recreates the window (`key(full)`) undecorated and sized to its monitor's bounds instead of `WindowPlacement.Fullscreen`.

## Version 1.0.0: first public release

- The first public release: the app as of development build 1.6.4, plus Apache 2.0 (`LICENSE`, `NOTICE`, `AppInfo.LICENSE`), the public README, these notes moved out of it, and the tag-triggered release workflow.
- **Numbering restarted at 1.0.0.** Android `versionCode` = 1,000,000 + MAJOR·10000 + MINOR·100 + PATCH (1.0.0 → 1000000), so public builds are always above the development builds (dev 1.6.4 = 10604) and Android installs them as upgrades. `Config.xcconfig` uses the same number. The desktop installer compares 1.0.0 < 1.6.x: uninstall a development build first (notes in `%APPDATA%\Signotes` stay).
- `Changelog.entries` holds public versions; `Changelog.devBuilds` the development history, shown in the app under "Before 1.0" as "dev 1.6.4" and so on.

---

# Before 1.0: development builds

The notes below use the development numbering (1.1.0–1.6.4).

## Version 1.6.4: toolbar polish

- **Eraser tool:** `PageTool.Erase` on the ribbon (icon `IcoEraser`, key E). The canvas still sees Draw + `Tool.Eraser`; the Draw panel no longer lists the eraser; the Eraser panel has its size. `AppState.drawTool()` maps an old saved `tool = eraser` to the pen.
- **Quick ink (`QuickInk` in ToolPane.kt):** for Draw and Eraser, the first three colours of the active swatch group (the highlighter's own list for the highlighter) and S / M / L = 0.6×, 1×, 2× the tool's default width, on the header (stacked) and the phone ribbon (one row).
- **Zoom kept with the panel open:** `InkCanvas(fitWidth = page area width)`; 100% means the page fits the whole page area, so opening the panel narrows the view without rescaling. Sideways scroll is on whenever the page is wider than the view.

## Version 1.6.3: version footer and changelog

- The landing page shows `Signotes <version> · Changelog` at the bottom; tapping it opens the changelog (`Changelog.kt`, newest first, this device's version marked in orange).
- **With every version bump in `AppInfo.kt`, add an entry at the top of `Changelog.entries`.**

## Version 1.6.2: Boox pen, working

- **onyxsdk-pen 1.5.5 + onyxsdk-device 1.3.6**, transitive, excluding `pub.devrel` (easypermissions, JCenter-only), `com.android.support`, `mmkv` and `onyxsdk-geometry`. 1.4.12 initialised and armed but delivered no pen events on current firmware. The Boox repository is also declared over plain HTTP (some versions are only served that way). `jniLibs.pickFirsts += "**/*.so"` in `androidApp`.
- **Host fallback:** the layer attaches to the window's decor view first; after two strokes with no SDK events it re-attaches to a transparent overlay `SurfaceView`, then gives up. Coordinates always come from the decor view.
- `setEraserRawDrawingEnabled` was dropped (its signature changed in 1.5).
- Full write-up: the *Boox Low-Latency Pen Implementation Guide* in the project documents.

## Version 1.6.1: Boox pen safety net

- Strokes are taken from the SDK's point list or, if that doesn't come within 120 ms of pen-up, from the begin / move / end stream; once per stroke.
- **Backup recording:** while the layer is armed, the canvas records stylus strokes silently; if the layer hasn't delivered within 600 ms of pen-up, the backup is saved and counted as a miss (`PenLayer.missed`). Two misses switch host or turn the layer off for the session.
- **Status** under Settings → Boox pen (`PenLayer.status`): start-up, arming (area, exclusions, width, brush), pen down, each stroke's source, misses, errors. Also logged as `SignotesBooxPen`.

## Version 1.6.0: Boox hardware pen (milestone 13)

- **What it does:** on Onyx Boox tablets, pen, pencil and marker strokes in Draw mode are drawn by the e-ink firmware as the pen moves (Onyx pen SDK raw drawing, A2 mode). On pen-up the SDK hands over the stroke's points; `InkCanvas` turns them into page coordinates and saves an ordinary `Stroke`, so undo, sync, recognition and export are unchanged. The SDK's pen-up refresh clears its preview and the canvas's drawing takes its place.
- **Code:** `platform/PenLayer.kt` (common API: `PenLayerSpec` area / exclusions / colour / width / brush, `PenGuards`, `PenBlock()`, `Modifier.penExclude()`); `PenLayer.android.kt` (Boox check, lifecycle, fallback); `BooxPen.kt` (all Onyx SDK calls); desktop and iOS stubs. `SignotesApplication` runs `HiddenApiBypass` in `attachBaseContext`, on Boox only.
- **When it's on:** Settings → Input → Boox pen (Boox only, default on), Draw mode with pen, pencil or marker, no dialog or menu open (`PenBlock` in every Popup and Dialog), not typing. Undo/redo/zoom, the panel handle and the phone tool sheet are excluded areas. Highlighter, eraser, fill, lasso, select and text use the ordinary path; the pen's eraser end stays with the app's eraser.
- **Brushes:** pen → fountain (pressure on) or plain line; pencil → charcoal; marker → marker. Width = tool width × zoom.
- **Gestures:** the first finger touch after a stroke cycles the SDK renderer so the panel leaves its fast mode (may flash once).
- **Build:** the Boox Maven repository (`repo.boox.com`, group `com.onyx.android.sdk` only); onyxsdk-pen 1.4.12, -base 1.7.7, -device 1.2.31 (not transitive), RxJava 2; hiddenapibypass 4.3 in `androidApp`. Other platforms don't get these.
- **Boox power management** can freeze apps it doesn't know: if Signotes stops launching, add it to the Boox keep-alive / app freeze exceptions list.
- **Logs:** `adb logcat -s SignotesBooxPen:* RawInputReader:* OnyxPen:*`.

## Version 1.5.1: e-ink polish

- **Settings → E-ink display** (`prefs.eInk`): `Sg` greys pulled towards black or white (mute #333, dots #8A8A8A), opaque white map canvas and page tiles, black 2.5 px page-tile outlines (`Sg.pageTileLineWidth`), darker ghost tiles, and no animated transitions between views. Turning it on also turns off Map drift and pen prediction.
- **Settings → Pen prediction** (Android, `prefs.penPrediction`, `PenPredictor.setEnabled`).
- **Sync waits for a pause:** `requestSync` and the 3-minute foreground sync wait until there has been no pen, touch, mouse-button or key input and no saved edit for 10 s (`SYNC_IDLE_MS`, `AppState.waitForIdle`). Hovering and mouse movement don't count. The Sync button, start-up, closing and background sync are unchanged.
- **Status square:** saving no longer turns it white; only a running sync does.

## Version 1.5.0: private images and protected files (milestone 12)

- **Images in private pages are encrypted.** `Repository.storeAsset` writes a private page's image as an `SGNE` file named `p-<HMAC(master key, image)>.<ext>`, so the name says nothing about the picture and the plain fingerprint never appears. `readAsset` decrypts. `convertPrivacy` now also moves a page's images to the right kind (`remapAssets`), rewrites `objects.json` with the new names, and removes copies no page uses (`pruneAssets`); an open editor of that page reloads.
- **Older private images:** after unlock, once per constellation and device, `AppState.sealOldImages` encrypts the plain images of private pages (`prefs.imagesSealed`).
- **Sync removes assets:** an asset that was synced before and is now gone on one side is removed on the other (OneDrive copy deleted; a local copy only if no page here uses it, otherwise it's sent back). So plain copies of images that became private leave OneDrive.
- **Password-protected Signotes files** (`export/Protect.kt`): `SGNX` · version · PBKDF2 rounds (120,000) · salt · AES-256-GCM of the whole ZIP, keyed by a file password (not the master password). Export asks for one (twice, at least 6 characters) whenever private pages go in, and offers it for any other Signotes file. Import recognises the file and asks for its password. Every constellation: if private pages turn up while building the file, the dialog asks for a password first.
- **Imports** re-encrypt a private page's images and give plain pages plain names.

## Version 1.4.0: constellations, round 2 (milestone 11)

- **Private constellations.** Edit a constellation → *Private constellation*. Every page in it is encrypted (`Repository.allPrivate`, set from the registry's `isPrivate` whenever a library opens; `convertAll` rewrites the files when the flag changes). Locked: the tabs, menu, picker and catalogue show the code and name with a padlock and no counts; switching to it asks for the master password; locking while it's on screen moves to a constellation that isn't private, and the app never starts in one. Notebooks and pages keep their own flags; a page moved out of a private constellation is rewritten plain unless it's private itself (`Transfer` converts after copying). Structure (`library.json`, `page.json`: names and titles) stays plain, as for private notebooks.
- **De-private.** *Make not private*: untick the toggle (needs the password; decrypts what no other rule keeps private). *Clear private settings inside…*: in Constellations ▾, the constellation dialog, and the map menu of a notebook with private content; a confirmation counts the notebooks and pages it changes.
- **Links into other constellations.** `AppState.foreignPages` finds where each unresolved link end lives (opening the other libraries briefly) and the map draws them as dashed ghost tiles with the other constellation's code in a box (notebook view, and loose pages on the main map). Opening one asks first, then loads that constellation (with the password if it's private and locked). The Links dialog lists them too; Unlink removes both copies.
- **Constellation code on IDs leaving the app.** PDF headers, footers, contents and bookmarks, PNG headers and Markdown carry `WORK·CW-2612050003`; `signotes.json` records the constellation. Tap the page ID in the page header to copy it, with the prefix.
- **Export and import whole constellations.** Export → *<CODE> constellation* (all formats) and *Every constellation* (Signotes file only). The Signotes file holds `constellations.json` and a folder per constellation (`constellations/<CODE>/library.json`, `pages/`, `assets/`). Importing it merges each into the constellation with the same id, or recreates it (a clashing code gets a new one). Page and notebook files import into the constellation on screen, as before.

## Version 1.3.3: desktop input, shortcuts, status square

- **Middle-drag pans everywhere:** map (also over a tile), page, tree, Open list and shelf (`ui/MiddleDrag.kt`, `isMiddlePress` in `platform/Mouse.kt`; desktop also reads the AWT event).
- **Formatting a selection on desktop:** clicking the side panel took the focus from the text field, which dropped the selection, so formatting went to the whole box. `PageEditor.onFieldValue` / `onFieldFocus` keep the selection through the focus change, and after formatting the field takes back the cursor with the same selection (`textRefocus`).
- **Text shortcuts:** Ctrl+B bold, Ctrl+I italic, Ctrl+U underline, Ctrl+Shift+X strikethrough, Ctrl+] / Ctrl+[ size; on the selected text while typing, else on the selected text boxes.
- **Tool letters:** B draw (again: pen), W lasso, V select, P hand, T text (edits a lone selected text box). D / L / S / H still work. The pen moved from P to B.
- **Settings → Keyboard shortcuts…** lists them all (`SHORTCUTS` in `ui/Keys.kt`).
- **Save and sync status is one square:** green synced, white syncing or saving, red sync error, grey offline; a cross inside = save error.

## Version 1.3.2: text formatting, zoom, paper

- **Typing isn't interrupted by sync.** Sync and autosave used to end the text edit before saving (`flushAll` → `endTextEdit`), which took the cursor away. They now save the text as typed so far (`PageEditor.checkpointText`) and leave the box open; the undo step is still recorded when the edit ends.
- **Formatting applies to the selection.** Select words in a text box and change typeface, Bold / Italic / Underline / Strikethrough, size or colour: only the selection changes. With nothing selected it applies to the whole box; boxes picked with Select change as a whole; with no box, it sets the style for new text. The panel shows the selection's style (a toggle is on when the whole selection has it). Size and colour now change the text being edited (before, size only changed new boxes).
- **Storage:** `TextBox.runs` (`model/RichText.kt`): styled ranges that differ from the box's own style (null fields keep the box style), so older boxes are unchanged. Typed characters take the style of the character before them. Drawn as an `AnnotatedString` on the canvas, in the editing field (a visual transformation) and in PNG export; PDF lays out styled pieces per line (each line as tall as its biggest text); Markdown wraps each styled stretch in its own markers.
- **Zoom.** − / % / + beside undo and redo (tablet and desktop); click the % for page width. Zoom now also goes out to 50%, with the page centred and the margins in the canvas colour. Pinch and Ctrl + wheel as before.
- **Paper.** New **Pixel grid** (fine squares, every 8th line stronger). The Paper dialog (tool panel footer, and Page details) now sets **spacing** and **dot size / line thickness** per page, with Reset. Stored in the page's `paper` field as `grid;20;1.2` (plain `grid` = defaults), so nothing else changes; older app versions show such pages as Dot grid.

## Version 1.3.1: making constellations from the landing page

- **Long-press New** (or right-click on desktop): New loose page / page in the chosen notebook, Notebook…, Constellation….
- **"New pages go into" picker:** the constellation drop-down ends with + New constellation….
- **Map card** shows the active constellation (`CODE · Name`) under its title. **Long-press it** (or right-click) for the constellation catalogue: each constellation as a square tile floating on a dotted canvas (code box, counts, name; the open one has a heavy frame). Click a tile to open it; ✎, long-press or right-click to edit (rename, change code, delete); the dashed tile makes a new one. Tiles drift slowly when Map drift is on.
- The edit dialog gains **Delete…** (not MAIN), with a confirmation.

## Version 1.3.0: Constellations (milestone 11, round 1)

A constellation is a separate map with its own notebooks, pages, folders, groups and links, its own database on the device and its own folder in OneDrive. Your existing library is the first one, **MAIN**; nothing moved on disk or in OneDrive.

- **Map tabs.** A row above the map and tree shows the loaded constellations (code and name). Click one to switch; each keeps its own map scene and camera. × unloads one (its database closes; its page tabs stay, greyed, as `CODE · title`).
- **Constellations ▾** lists every constellation with notebook and page counts (also for unloaded ones), and has New constellation…, Edit (name and 4-character code) and Delete (not MAIN; asks first). Ctrl+K opens a quick switcher. The landing page has the same picker beside "New pages go into".
- **Opening a page of another constellation** (a greyed tab): if it's loaded it just switches; if not, it asks "Open …? This loads the CODE constellation" first.
- **Move to constellation…** in the map menu for notebooks (with their pages and groups) and for loose pages. It asks to confirm, copies the files exactly as stored (private pages stay encrypted; unlock first), gives the notebook a new ID if its code is taken there and says so, keeps links to pages left behind, and leaves tombstones so the move reaches your other devices.
- **Sync.** Every sync merges the registry (`/Signotes/constellations.json`: names, codes, counts) and fully syncs MAIN plus the loaded constellations. Every constellation fully syncs on the Sync button, when the desktop app closes (window hides, up to 20 s), after 5 minutes without input on desktop, and 3 minutes after leaving the app on Android (WorkManager, cancelled if you come back). MAIN stays in `/Signotes/`; others live in `/Signotes/constellations/<id>/`. A constellation opened for the first time on a device fetches straight away.
- **Storage.** `data/Constellations.kt` (registry, paths), `Repository.open(root, dbFile)`, one `SyncStore` state per constellation (the account stays shared), `data/Transfer.kt` (moves). Prefs gain `activeConstellation`, `loadedConstellations`, `constellationScenes`, `tabOwners`, `tabTitles`.

**Next round:** private constellations (and *Make not private…* / *Clear private settings inside…*), links into other constellations as ghost tiles with the load prompt, the constellation prefix on page IDs in exports and Copy ID, and exporting / importing a whole constellation.

## Version 1.2.5: menu sizes

- **Page right-click menu** is a compact list (200–280 dp wide), with the map menu's hover highlight, instead of stretching across the window. The Insert menu and the swatch group menu get the same cap.

## Version 1.2.4: mouse selection, tile tweaks

- **Mouse on the map** (desktop, or a mouse on a tablet): a single click selects a tile (orange frame), a double click opens it (notebook, page, or rename for a group or folder), and click-and-hold, or press-and-drag, moves it. Clicking empty space clears the selection; holding on empty space pans. Touch and pen keep tap to open and long-press for the menu.
- **Page tiles** are white at 90% opacity, so the canvas shows through slightly.
- **Notebook tiles** are `#1F1D07` (a very dark olive). The colour marker on the tile has no border; zoomed-out squares keep their outline.

## Version 1.2.3: tile colours

- **Colours from the reference tiles.** Notebook tiles `#111111` with white code and title, a light grey description (`#CFCFCA`) and warm grey count, date and subheading (`#8C8C87`). Page tiles `#F8F8F4` with a 1 px `#D9D9D4` outline, near-black title and warm grey (`#8A8A85`) ID, date and subheading. Code boxes have a thinner 1.5 px line (tile and badge).
- **Page tile date** is now in the notebook tile's proportion (18/230 of the tile width), with the ID in the same proportion as the page count; the title moves up to suit.

## Version 1.2.2: canvas colour

- **Map and tree canvas** default to a warm off-white, `#F5F5F0` (`Sg.canvas`; a warm near-black in dark mode), so white page tiles stand out. Labels beside zoomed-out squares use the same colour behind them.

## Version 1.2.1: notebook tiles and right-click

- **Notebook tiles are white on black** (the notebook badge too, with no drop shadow), so they stand apart from the white page tiles. In dark mode they invert the other way.
- **Right-click, second attempt.** A new `Modifier.onRightClick` (`ui/RightClick.kt`) reads raw press and release events instead of gesture detection, and counts the click if either the press or the release reports the right button. The map and the page canvas both use it; a right-drag on the page still pans.

## Version 1.2.0: map polish

- **Tiles follow the prototype.** Page tiles: colour square top right, page ID and a large date right-aligned beneath it, bold title and subheading on the left. Notebook tiles: code box top left, page count and last-edited date on the right, description in the middle, name and subheading along the bottom.
- **Compact pages keep their details.** Compact tiles (the toolbar's *Compact pages*) now show ID, date, title and subheading, smaller. Before, they showed the title only, which is what desktop looked like with Compact pages on.
- **Squares grow into tiles.** Zooming in, each square grows into its tile and slides into the top-right corner; the name beside it fades out and the tile's contents fade in. Eased both ways. Zoomed out, names sit to the right of their squares at a fixed 13 px, as in the prototype.
- **Smooth wheel zoom.** Mouse-wheel notches add up and the view glides to the result about the pointer.
- **Notebook badge.** Opening a notebook from its tile morphs the tile into the badge at the bottom left. Click the badge to unfold it: page and group counts, subheading, description, Edit and Export links. Click again to fold.
- **Delete page** in the map's page menu (long-press or right-click), with a confirmation.
- **Right-click on desktop.** The map and the page read the right button from the AWT event as well as Compose's button state, and the map menu opens on release, so it isn't dismissed by the same click.
- Menu rows highlight under the mouse.

## Version 1.1.0: look and feel

- **Version and author:** set once in `shared/src/commonMain/kotlin/app/signotes/AppInfo.kt` (now 1.1.0, by saun_dere). Android (`versionName`, and `versionCode` = 10100 for 1.1.0), the desktop installers (version, vendor, copyright) and Settings → About all read it. The iOS settings in `iosApp/Configuration/Config.xcconfig` are kept in step by hand until the Xcode project exists.
- **Map tiles:**
  - Every tile is a square: notebooks 240, pages 200, compact pages 120, links to other notebooks 110 (world units).
  - Page tiles have a 1 px border on a white ground. Notebook tiles keep their heavy border on a very light cream ground.
  - Titles wrap onto several lines instead of being cut off.
- **Map drift** (Settings, off by default): tiles float a few units around their place. Only the drawing moves; positions, hit-testing and the saved layout don't.
- **Zoom transitions:**
  - Moving between views zooms: going deeper (landing → map → page) grows the new view in; going back shrinks it away.
  - A page opened from a map tile grows out of that tile, and shrinks back into it on the way back.
  - The landing cards zoom in one after another when the landing appears.
- **Smoother panels:** the tool panel slides in from the right (from the bottom on phones) and back out.
- **Light and dark mode** (Settings → Appearance, light by default): dark changes the app around your pages. Pages stay white, so ink colours look the same, and exports always use light colours. On Android the status bar icons follow.
- **Page view:**
  - **Clear page:** a Clear button in the header (Clear page… in the phone menu and the right-click menu), with a confirmation. One undo brings everything back while the page is open.
  - **Back arrow:** now an arrow in a square box, everywhere.
  - **Saved + Synced:** save and sync share one field in the page header, each with a square in the same style (filled when done, outlined while working, red on error).
- **Notebook colour:** the last of the eight colour places opens a colour selector (saturation/brightness square, hue strip, hex). When a notebook has a custom colour, that place shows it.
- **Android:** a launcher icon (adaptive, with a themed monochrome layer).
- **Desktop:**
  - The landing cards are smaller, at most 280 dp, with margins around them.
  - **Right-click:**
    - On a map tile: its menu.
    - On empty map space: New notebook here / New loose page here (inside a notebook: New page here / New group). New tiles appear where you clicked.
    - On a page: Undo, Redo, selection actions, Text box here, Insert image, Clear page, Page details, Export.
    - A right-drag still pans.
  - **Mouse back / forward buttons:** back goes one level up (page → map, notebook → library, map → landing); forward goes one level down (landing → map, map or list → the page opened last).


---

# Milestone notes

The notes written as each milestone landed (1–10; later milestones are in the version notes above).

## What milestone 1 does

- **Landing page:** the mark, "get it all out of your head.", and the **New / Open / Map** cards over a blurred view of your library.
  - Swipe up (or press Map) to reveal the map.
  - The landing page shows only on first launch or when you press the Signotes button. Otherwise the app reopens your last view.
- **Notebooks:** create and edit them: name, 2-character ID (validated, never XX), subheading, description, and colour (8 presets plus any hex value).
  - Deleting a notebook keeps its pages as loose pages.
- **Pages:**
  - IDs follow the `CODE-YYMMDDNNNN` format and are computed live.
  - Loose pages use `XX`.
  - Each page has an editable title, subheading, date, tags and paper (dot grid, grid, lines, clear).
  - Pages can be moved between notebooks; the ID follows the move.
- **Ink:** an infinite page with pen, pencil, marker, highlighter and stroke eraser.
  - Pressure width for pen and pencil.
  - Swatches: up to 12; long-press one to change or remove it.
  - Size, undo/redo, and **Stylus only** (fingers scroll, the pen draws).
  - The Hand tool always scrolls.
  - A stylus's eraser end erases.
- **Tabs:** open pages stay in tabs. **Close all tabs** is in the top bar and in the page view.
- **Autosave:** ink is written 600 ms after you stop. Only the band you touched is rewritten.
  - The status square shows green for saved, white for saving, red for an error (it retries every 5 s).
  - Ink is also written when the app goes to the background or the window closes.

## What milestone 2 adds: Map & Tree

- **Map (library):**
  - Folders are dashed circles; notebooks are colour squares with names; loose pages are small black squares.
  - Zooming in turns everything into tiles. Notebook tiles show the ID box, colour, page count, last-edited date, name, subheading and description. Loose pages show the page tile.
  - Zoom moves in discrete steps (dots → squares with names → tiles), with hysteresis and an animated change, so the map never sits half-way.
- **Inside a notebook:** tap a notebook to go in.
  - You see page tiles, groups as dashed rectangles, link lines, and grey tiles for pages linked from other notebooks.
  - The notebook's info panel sits at the bottom left, and **← Library** goes back.
- **Gestures:**
  - Drag empty space to pan; pinch or use the mouse wheel to zoom.
  - Tap to open; drag a tile to move it; long-press for a menu.
  - Tap a group's or folder's name to rename it; drag a group's name or border to move the whole group.
- **Drag to move:**
  - A loose page dropped onto a notebook is filed there (its ID changes from XX).
  - A page dropped into a group joins it; dragged out of its group, it leaves.
  - A notebook dropped into a folder's circle joins that folder; dragged out, it leaves.
  - Drop targets light up orange.
- **Toolbar:**
  - **+ New page** goes into the open notebook, otherwise it makes a loose page.
  - **+ New notebook** (library) or **+ New group** (inside a notebook).
  - **Map / Tree**, **Compact pages** (tiles collapse to a colour square and title), **Links**, **Fit**.
  - **Search** with All / Notebooks / Groups / Pages. Non-matches fade, and the results list jumps to a notebook, group or page (or opens the page).
- **Tree:** notebook → group → page, with "No group" and XX Loose pages.
  - Rows show code, name, subheading, page count, last edit; ID, title, link count, date.
  - The tree has a filter.
  - Drag a page by **⠿** onto a notebook, group, No group or Loose pages to move it. Hovering over a closed notebook opens it.
- **Folders:** pick or create one in the notebook edit dialog.
- **Docking:** drop a notebook onto another notebook to make a new folder holding both (or join the target's folder). Inside a notebook, drop a page onto another page to make a new group holding both (or join the target's group). An orange label shows what will happen, and a new folder or group opens its rename dialog.
- **Layout:** positions are saved, so the map looks the same next time. The landing page background is now the real map, blurred.
- **Back (Android):** from a page to the map, from inside a notebook to the library, from the map to the landing page.

## What milestone 3 adds: page tools

- **Tool buttons:** Draw, Lasso, Select, Hand and Text in the page header. Tap the active tool again to show or hide its panel.
- **Draw:**
  - Pen, pencil, marker, highlighter, **fill** (draw a closed shape and it fills with a light version of the colour) and eraser.
  - The stylus's eraser end always erases.
- **Swatch groups:**
  - Pick a group in the Draw panel. **Groups…** creates, copies, renames and deletes groups.
  - Each group holds up to 12 colours; long-press a swatch to change or remove it.
- **Lasso:**
  - Three shapes: **Box**, **Freeform**, or **Polygon** (tap the corners, then tap the first corner to close).
  - Ink is picked if at least half of it is inside; text and images if their centre is inside.
- **Select:** tap one stroke, text box or image.
- **Selection actions (Lasso and Select):**
  - Drag inside the orange box to move.
  - Recolour from the swatches, change text size, Duplicate, Delete, Deselect.
  - Drag an image's corner to resize it.
- **Text:**
  - Tap the page to type; tap existing text to edit it.
  - Typeface: Geist Mono (default), Geist, Geist Serif or Geist Pixel.
  - **B**old, *I*talic, Underline and Strikethrough, plus size and colour, apply to the box being typed in, to selected text boxes, and to new text.
  - Formatting covers the whole box; formatting single words is a later step.
  - Empty text boxes are dropped.
- **Images:** **Insert › Image…** (Android and desktop; the iPad picker comes with the iOS build).
  - Images are stored once by fingerprint in `assets/`.
- **Gestures:** with **Stylus only** on, a two-finger tap undoes and a three-finger tap redoes.
- **Links:**
  - **Link** in the header shows linked pages (Open, Unlink).
  - **Link a page…** searches every page; **Link to a new page** makes and opens a linked page in the same notebook.
  - Links show on the map as lines, and as grey tiles across notebooks.
- **Page dialog:** now also sets the page's group.
- **Undo/redo:** covers everything: ink, erasing, moves, recolours, deletes, duplicates, text and images.

## What milestone 4 adds: private pages

- **Master password:**
  - Set it in **Settings → Private pages**, or the first time you make something private.
  - One password opens every private page and notebook.
  - **There is no recovery.** A forgotten password means private pages can't be opened.
- **Private pages and notebooks:**
  - Use the **Private** switch in the Page dialog, or **Private notebook** in the notebook dialog.
  - Every page in a private notebook is private.
- **Locked:**
  - Private pages show their title, ID and date only, with a padlock on the map, tree, Open list and tabs.
  - Search matches only their title and ID.
  - Opening one, or entering a private notebook, asks for the password.
- **Unlock and Lock:**
  - **Unlock** and **Lock** buttons sit in the top bar and the page header.
  - Signotes locks again after idle time (Never / 1 / 5 / 15 / 30 min; 5 by default).
  - It also locks after 30 seconds in the background (switchable).
- **Fingerprint, face or device PIN (Android):**
  - Turn it on in Settings.
  - The master key is wrapped by an Android Keystore key that only works for 15 seconds after you authenticate.
- **Encryption at rest (Android, desktop):**
  - A private page's ink chunks and its text/image list (`objects.json`) are encrypted with AES-256-GCM.
  - The master password is stretched with PBKDF2-HMAC-SHA256 (60,000 rounds) into a key that unwraps a random master key.
  - Changing the password re-wraps the master key; pages aren't rewritten.
  - Making a page private, or public again, rewrites its files.
- **Not yet:**
  - Inserted images (`assets/`) are not encrypted.
  - On iOS private pages are hidden behind the password and Face ID / Touch ID, but not encrypted until the iPad build adds CryptoKit.
  - Desktop unlocks with the password only.

## What milestone 5 adds: export and import

- **Where:**
  - **Export** in the page header, the map toolbar, the long-press menu on map tiles, and each notebook row in the tree.
  - **Settings → Export and import** for full backups and importing.
- **What to export:** one page (with a page finder), one notebook (with a notebook picker), or everything.
- **Formats:**
  - **PDF:** vector ink and real text, embedded in the Geist typefaces, so it stays sharp and you can select and search the text.
    - A4 sheets with a header (title, subheading, notebook code, page ID, date) and a page footer. Long pages run over several sheets.
    - Notebook and full-library PDFs start with a contents page that links to every page, and have bookmarks.
  - **PNG:** one page as a single image, 1600 px wide, drawn by the same code as the canvas.
  - **Markdown:** typed text (bold, italic, strikethrough kept) and images in reading order.
    - A single page without images is a `.md` file; anything else is a `.zip` with an `index.md`, one folder per notebook, and `assets/`.
    - Handwriting isn't text until milestone 7.
  - **Signotes file (`.signotes`):** a ZIP with `library.json` (folders, notebooks, groups, links), each page's row, ink bands and `objects.json`, and the images.
- **Import:**
  - Reads `.signotes` files and merges them: new items are added, and an item already here is replaced only if the file's copy is newer. Nothing is deleted.
  - A notebook ID already in use gets a new one, and the result lists the change.
  - If the file holds private pages, Signotes asks for the master password first and encrypts them as they're imported.
- **Private pages:**
  - Locked private pages are left out of exports, and the dialog offers Unlock.
  - In a Signotes file, unlocked private pages are written unencrypted; the dialog warns about this.
- **Saving:** the system save dialog on Android (so you can pick OneDrive, Drive or Files) and a save dialog on desktop. File names follow `YYMMDD Signotes <page or notebook>.<ext>`.
- **Not yet:**
  - iOS save and open sheets come with the iPad build.
  - PDF text supports Western European characters (WinAnsi); others show as `?`.

## What milestone 6 adds: OneDrive sync

- **Setup (once):**
  - Register the app in Microsoft Entra ID: a public client, redirect URIs `signotes://auth` and `http://localhost`, and delegated permissions Files.ReadWrite, offline_access and User.Read.
  - The Application (client) ID is set in `shared/src/commonMain/kotlin/app/signotes/sync/OneDrive.kt` → `SyncConfig.CLIENT_ID` (`75529b79-22f2-41ba-9ef2-66e57a9d1747`). Sync stays hidden if it is empty.
- **Sign in:**
  - **Settings → OneDrive sync → Sign in to OneDrive…** opens Microsoft sign-in in the browser (personal or work account), then returns to the app.
  - It uses OAuth with PKCE and no client secret. The refresh token stays in the app's private storage.
  - On Android sign-in opens in a Custom Tab, in Chrome (or Edge) when installed. Some privacy browsers lose the request between Microsoft's two sign-in sites and show "must include a 'client_id'".
- **Where:** a **/Signotes** folder at the top of your OneDrive:
  - `library.json` holds folders, notebooks, groups and links.
  - `keys.json` holds the master password's public part.
  - `pages/<id>/` holds each page's `page.json`, `chunk-NNN.ink` bands and `objects.json`.
  - `assets/` holds images.
- **When:**
  - A few seconds after start, then every 3 minutes while open.
  - 15 seconds after an edit, when the app comes back to the front, and when it goes to the background.
  - Tapping the status in the top bar or page header syncs now.
- **How:**
  - Only changed files move: each file is compared with how it was when both sides last agreed. OneDrive's change list (delta) means nothing is rescanned.
  - Edits on both sides merge: notebooks, groups, links and page details per record (newer edit wins); ink stroke by stroke (no ink is lost); text boxes and images by item.
  - A page with unsaved edits open is left for the next round. Open pages reload after sync changes them.
  - Deleting syncs as tombstones. Each device keeps its own map positions.
- **Private pages:**
  - Their files go to OneDrive encrypted. OneDrive never sees the ink or text.
  - The master password follows you to a new device (you still enter it there).
  - If two devices already had different master passwords, sync pauses and Settings asks for the other device's password. This device then switches to it and re-encrypts its private pages.
- **Not yet:**
  - Background sync while the app is closed (WorkManager / BGTaskScheduler) comes with milestone 8.
  - iOS sign-in comes with the iPad build.
  - Work or school accounts list changes across the whole drive (Microsoft only lists single folders for personal accounts), so their first sync takes longer.

## What milestone 7 adds: handwriting recognition

- **Setup:** in **Settings → Handwriting**, choose the language and tap **Download model**. The model is about 20 MB, downloaded once per language, and runs entirely on the device (Google ML Kit Digital Ink).
- **Background recognition:**
  - Every page with ink is recognised in the background, one page at a time, and again a few seconds after you change its ink.
  - The result is cached per page in `pages/<id>/inktext.json`, encrypted for private pages, together with a fingerprint of the ink, so it's only redone when the ink changes.
  - The cache syncs, so other devices (and desktop, which can't recognise yet) get the text without redoing it.
- **Search:**
  - Map search, the search results list and the tree filter also match handwritten words. Results show the matching handwriting.
  - Locked private pages stay out of search.
- **Convert to text:**
  - Select ink with the Lasso or Select tool, then tap **Convert to text** in the panel.
  - The ink becomes a text box at the same place, sized to the writing, using your current text formatting. Undo brings the ink back.
- **Live Handwriting (Pen tool):**
  - Turn it on in the Draw panel with the Pen selected.
  - After a 1.5-second pause, the pen writing since the last pause becomes a text box in the pen's colour, using the current text formatting.
  - Words written right after the previous box, on its line or the next one, join that box.
  - Strokes that aren't writing (tall drawings) stay as ink. Undo brings the ink back.
- **Exports:**
  - PDFs get the recognised text as an invisible layer over the ink, so the handwriting can be searched and copied.
  - Markdown includes it as paragraphs, in reading order with typed text and images.
- **How lines are found:**
  - Pen, pencil and marker strokes are grouped into lines by vertical overlap. Dots and accents join the nearest line, and wide gaps split columns.
  - Each line is recognised with its writing area and the text before it as context.
  - Highlighter, fill shapes and very tall strokes (drawings) are left out.
- **Not yet:**
  - iOS recognition (the ML Kit iOS library) comes with the iPad build.
  - Desktop recognition is an open decision; desktop already searches text recognised on other devices.

## What milestone 8 adds: polish

- **Pen prediction (Android):**
  - The ink you're drawing gets a short tail to where the nib is about to be, a few milliseconds ahead, so ink feels attached to the pen.
  - It uses `androidx.input:input-motionprediction` 1.0.0, which uses the system's predictor where the tablet has one. Only the live stroke is extended; saved ink is exactly what you drew.
- **Palm rejection:**
  - **Settings → Input → Palm rejection** is on by default, shown when Stylus only is off.
  - While the pen touches or hovers, and for 1.5 seconds after, a finger or palm doesn't draw (it still scrolls).
  - If a palm started a stroke and the pen then came down, that palm stroke is dropped.
  - **Stylus only** still turns finger drawing off entirely.
- **Background sync (Android):**
  - WorkManager syncs every 30 minutes on any network, and once about 20 seconds after you leave the app. Edits made just before closing reach OneDrive even if Android shuts the app.
  - Nothing runs until you're signed in.
- **Large notebooks:**
  - The map's layout compares only neighbouring tiles once a view has more than 120 items, using a grid, so notebooks with hundreds or thousands of pages stay smooth.
  - The first view is pre-arranged for up to 1500 items (was 400).
- **Live Handwriting:** the Pen tool's auto-convert switch is now named **Live Handwriting**.
- **Still open:**
  - ~~Front-buffered ink rendering~~ done after milestone 10 (see "Low-latency ink").
  - Loading only the bands on screen for very long pages.
  - Desktop pen-tablet pressure.
  - iOS background sync (BGTaskScheduler) and Apple Pencil hover, with the iPad build.
  - Two- and three-finger tap undo/redo still need testing on a device.

## Shelf (added after milestone 8)

- **What it is:** a hideable pane on the left of the map, opened and closed with **Shelf** in the map toolbar. It archives notebooks so a busy map stays calm.
- **Shelving:**
  - Drag a notebook tile on the library map onto the shelf. With the shelf closed, a **Shelf** strip appears at the map's left edge while you drag.
  - Or long-press a notebook and choose **Move to shelf**.
- **Shelved notebooks:**
  - They leave the map and the tree, along with their pages and groups.
  - Their pages still open from tabs, the Open list and links.
  - Map search still finds shelved notebooks, marked "On the shelf". A **Shelf: Names / All** switch in the search results chooses whether to match notebook names only (the default), or everything in shelved notebooks: their details, page titles, tags and recognised handwriting. Opening a page found that way leaves its notebook on the shelf.
- **Bringing one back:**
  - Drag the book sideways off the shelf onto the map; it lands where you let go.
  - Or tap it: that returns it to the map and opens it.
  - Opening a shelved notebook from search does the same.
- **Storage:**
  - A `shelved` flag on the notebook. It syncs, and counts as an edit.
  - The database moves to schema version 2 with a migration (`ALTER TABLE notebooks ADD COLUMN shelved`), so existing libraries keep everything.

## What milestone 9 adds: phone layout

- **When:** any window narrower than 600 dp gets the compact layout: phones, and tablets in split-screen. Tablets and desktop keep the full layout. It's chosen live, so rotating or resizing switches between them.
- **Top bar:** the logo, the **Map / Open** switch, a sync dot, **Tabs N ▾** (switch, close one, or close all) and **More ▾** (lock or unlock, Settings).
- **Page:**
  - **Header row:** back, title, **Tabs ▾** and **More ▾**. More holds New page, Insert image or text box, Links, Page details, Page date, Export, Delete, Lock and Settings.
  - **Second row:** the subheading, the sync dot and the save status.
  - **Third row:** the five tools, undo and redo, then the page ID and date (tap the date to change it).
  - **Tool panel:** a bottom sheet over half the page. Tap a tool again or × to close it; a "Draw ▴" tab at the bottom right brings it back.
- **Map:**
  - The buttons scroll sideways, with search and its scopes on a second row.
  - Search results fit the screen width.
  - The shelf opens over the map instead of beside it; drag notebooks onto it the same way.
  - The gesture hint is hidden.
- **Tree:** notebook rows show the page count and Map only. Page rows drop the date and use a smaller ID.
- **Landing:** the three cards stack, and the "new pages go into" row wraps.
- **Dialogs:** they already size to the screen.
- **Page header alignment:** the subheading starts under the title, not under the back arrow.
- **Not yet:** iPhone-specific touches come with the iOS build.

### Milestone 9b: swatches, highlighter, pencil and page zoom

- **Empty swatch slots:** every swatch row shows 12 places. Unused ones are dashed empty squares; tap one to add a colour.
- **Highlighter:**
  - Its own swatch row (up to 12), edited the same way as the other tools: long-press to change or remove, tap an empty slot to add.
  - **Opacity** slider, 10–90% in 5% steps. It applies to new strokes; each stroke keeps the opacity it was drawn with (stored in the alpha byte of its colour). Strokes from before this build stay at 38%.
  - **Overlaps darken** toggle. On: crossings build up, as before. Off: highlighter strokes of the same opacity are drawn solid into one layer that is faded once, so crossings stay one even tone. This is a display setting on this device and applies to all pages, PNG and PDF exports included (the PDF uses a transparency group).
- **Page zoom:**
  - Pinch with two fingers to zoom the page from 100% (page width fits the screen) up to 500%, and drag with two fingers to pan. On desktop, Ctrl + mouse wheel zooms around the pointer.
  - While zoomed, a single finger in Hand mode (or with Stylus only on) scrolls both ways.
  - A **150% ×** button at the top right shows the zoom; tap it to go back to fit width.
  - The pen keeps drawing while the other hand pinches. With fingers drawing, a second finger turns the touch into a pinch and the half-drawn stroke is dropped; a pinch never counts as a two-finger undo.
  - Zoom and position are kept per open tab, not saved with the page.
- **Pencil texture:** pencil strokes are drawn through a repeating grain tile tinted with the ink colour, so they look like graphite on paper. PNG exports keep the grain; PDFs keep the flat 82% pencil tone.

## What milestone 10 adds: desktop

- **Installer:** MSI and EXE for Windows (per-user, Start menu, desktop shortcut, upgrades in place), DMG for macOS, DEB for Linux. Version 1.0.0. The full Java runtime is bundled, so sync's HTTPS and sign-in work without extra setup. ProGuard is off for release builds.
- **App icon:** the Signotes mark on white, in `shared/icons/` (`.ico`, `.icns`, `.png`, source `.svg`); the window and taskbar use it too.
- **Window:** reopens at its last size and place (or maximised), falling back to the centre if that screen is gone. Minimum 480 × 560. **F11** toggles full screen.
- **Mouse and pen tablets:** the left button draws. Drag with the **middle or right button** (or a pen's barrel button) to pan. Wheel scrolls; Ctrl + wheel zooms.
- **Keyboard shortcuts** (Cmd instead of Ctrl on macOS; also work with a hardware keyboard on Android tablets):

  | Keys | Action |
  |---|---|
  | Ctrl+N | New page (into the "new pages go into" notebook) |
  | Ctrl+W | Close the page tab |
  | Ctrl+Tab / Ctrl+Shift+Tab | Next / previous tab |
  | Ctrl+M | Map |
  | Ctrl+, | Settings |
  | Ctrl+Z / Ctrl+Y or Ctrl+Shift+Z | Undo / redo |
  | Ctrl+= / Ctrl+- / Ctrl+0 | Zoom in / out / fit width |
  | Delete or Backspace | Delete the selection |
  | Esc | Clear the selection, finish typing |
  | D L S H T | Draw, Lasso, Select, Hand, Text |
  | P N M I E F | Pen, Pencil, Marker, Highlighter, Eraser, Fill |

  Single letters, Delete and Ctrl+Z are left to the text whenever a text field or text box has the cursor.
- **Images** are inserted in the middle of the view, sideways too when zoomed in (all platforms).
- **Not yet:**
  - Pen-tablet pressure: Windows reports pens to Java as a mouse, so strokes use a medium width. Needs a native bridge (Windows Ink / WM_POINTER).
  - Handwriting recognition on desktop (open decision). Desktop already searches text recognised on Android, through sync.
  - Windows Hello / Touch ID unlock: desktop unlocks private pages with the master password.
  - Code signing: unsigned installers show a SmartScreen warning ("More info → Run anyway") until a code-signing certificate is added.

## Low-latency ink (added after milestone 10)

- **What it does:** on Android 10 and later, the newest part of a pen or marker stroke is drawn straight into a front-buffered layer (androidx.graphics `CanvasFrontBufferedRenderer`), so ink appears at the next screen refresh instead of after the app's next frame.
- **How:**
  - A transparent, non-clickable `SurfaceView` covers the window above the Compose content; touches pass through it.
  - While the pen moves, each new piece of the stroke is drawn there as a round-ended line, in window pixels, clipped to the page.
  - The page canvas still draws the stroke as usual. When the stroke is saved, the overlay is hidden two frames later, once the canvas shows the saved stroke. A pinch or palm stroke hides it at once.
  - A stylus touching down asks Android for unbuffered input, so moves arrive as they happen rather than once per frame.
- **Which tools:** pen and marker. Pencil, highlighter and fill are see-through, and overlapping pieces would show darker joins, so they use the normal path.
- **Setting:** Settings → **Low-latency ink** (on by default; shown only on Android 10+). Turn it off if ink flickers or shows in the wrong place.
- **Not covered:** iPad (needs its own approach with the iOS build) and desktop.
