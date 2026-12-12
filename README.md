# Signotes
by saun_dere

**Get it all out of your head.**
Started as a little personal project. Left unsatisfied with a lot of the note-taking apps in the market, I just wanted to build something that works for me. The idea is to have the capability to do create quick notes first, and sort the organization out later.

Signotes is a handwriting-first note app for pen tablets. Write and sketch on infinite pages, file them in notebooks, and see everything at once on a map of your notes: notebooks, pages and the links between them. Your notes live on your device and sync through your own OneDrive.

Android tablets first; Windows, macOS and Linux desktop builds from the same code; iPad to follow.

---

# Structure
The structure of the workspace can be summarized as follows; [Constellation] -> [Notebook] -> [Pages]

Notes in the app are organized around Pages - individual, infinite-scrolling canvases to draw or write in. Each page comes with it's own unique handling ID for organization and searching. Pages can be organized into Notebooks, with their own 2-digit alphanumeric identifier. Pages unassociated with notebooks are kept as loose notes, with the XX identifier. Pages can be linked with each other, the links stay even across notebooks.

Constellations are individual workspaces, and are expressed in an overall Map view.

Map view is the standard organizational element of the workspace. Notes and Notebooks float freely on this whiteboard. Organization works by moving Pages into Notebooks, or grouping pages and/or Notebooks together. Constellations can also be illustrated as Tree view for more organized sorting.

Unneeded Notebooks can be shelved to declutter. Links will stay when notebooks get unshelved.

## Features

**Writing**
- Infinite pages with pen, pencil, marker, highlighter, fill and eraser; pressure-sensitive ink.
- Typed text boxes with mixed formatting, and images.
- Lasso, select, move, recolour; undo and redo (also two- and three-finger taps).
- Paper: dot grid, grid, pixel grid, lines or clear, with adjustable spacing and line weight.
- Zoom from 50% to 500%.
- Handwriting recognition on the device: search your handwriting, or turn ink into text.

**Organising**
- Notebooks with two-letter codes and colours, groups inside notebooks, folders, and loose pages.
- Every page gets a readable ID such as `CW-2612050003` (notebook, date, number).
- **The map:** notebooks and pages as tiles you can arrange, with links between pages drawn as lines. Zoom out for the overview, zoom in to read.
- **Tree view** and an **Open** list for quick access; search across titles, tags and handwriting.
- **Constellations:** separate maps for separate parts of your life (work, home, a project), each loaded only when you need it.
- A shelf to archive notebooks off the map.

**Private notes**
- Mark pages, notebooks or whole constellations private. One master password (plus fingerprint or face unlock on Android) opens them; their ink, text and images are encrypted on the device and in the cloud.

**Sync and export**
- OneDrive sync between your devices, merging changes made on both, and working fully offline.
- Export a page, a notebook or everything as PDF (searchable, with handwriting as hidden text), PNG, Markdown or a Signotes backup file. Backup files with private pages are password-protected.

**Made for pen tablets**
- Palm rejection and a stylus-only mode.
- Low-latency ink on Android, and pen prediction.
- **Boox e-ink tablets:** the display draws your strokes directly as you write, plus an e-ink display mode with higher contrast and no animations.
- Phone layout, desktop keyboard shortcuts and mouse support (Settings → Keyboard shortcuts).

---

## Download

| Platform | Get it |
|---|---|
| **Android** (tablet or phone, Android 8.0+) | The `Signotes-<version>.apk` on the [Releases](../../releases) page. Allow installs from your browser or file manager when Android asks. |
| **Windows** | Installer (`.msi`) built from source for now; see [Building](#building-from-source). |
| **macOS / Linux** | Build from source. |
| **iPad** | Not yet available. |

**Updating:** install the newer APK over the old one; your notes stay. The version on your device and what changed in each version are at the foot of the start screen: tap **Changelog**.

**Boox tablets:** Settings → Input → **Boox pen** is on by default. If Signotes doesn't launch after install, add it to Boox's list of apps allowed to keep running (app freeze / power management settings).

---

## Your data

- Notes are stored on your device, in the app's own storage (Android) or your user folder (desktop: `%APPDATA%\Signotes` on Windows, `~/Library/Application Support/Signotes` on macOS, `~/.local/share/signotes` on Linux).
- Sync is optional. With it on, Signotes keeps a copy in a `Signotes` folder in **your** OneDrive; nothing goes anywhere else.
- Private content is encrypted with a key only your master password unlocks. **There is no password recovery:** a forgotten master password means private notes can't be opened.
- Handwriting recognition runs on the device (Google ML Kit); the language model is downloaded once.

---

## Building from source

Signotes is Kotlin Multiplatform with Compose Multiplatform.

```
git clone <this repository>
```

- **Android:** open the folder in Android Studio and run the `androidApp` configuration.
- **Desktop:** `./gradlew :shared:run`; installers with `:shared:packageMsi` / `packageDmg` / `packageDeb`.

Full instructions (desktop installers, iOS, signing and releasing), the project layout, the milestone plan and the technical notes for each version are in **[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)**.

---

## Credits

- Typeface: [Geist Mono](https://vercel.com/font) by Vercel, under the SIL Open Font License (see `licenses/GeistMono-OFL.txt`).
- Handwriting recognition: Google ML Kit Digital Ink.
- Boox pen support: the Onyx BOOX pen SDK.

## AI disclosure

Signotes was built with some AI assistance. I directed the design and gestures, and built and tested
it on a real device (Boox Note Air 6c). Please report bugs through Issues.

## Licence

Copyright 2026 saun_dere.

Licensed under the **Apache License, Version 2.0**: you may use, modify and distribute Signotes, including commercially, provided you keep the copyright and licence notices and state what you changed. See [LICENSE](LICENSE) for the full terms and [NOTICE](NOTICE) for attributions.

The Geist Mono typeface is under the SIL Open Font License; libraries used at build time keep their own licences (listed in NOTICE).
