# Changelog

Versions follow MAJOR.MINOR.PATCH and are set in `shared/src/commonMain/kotlin/app/signotes/AppInfo.kt`.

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
