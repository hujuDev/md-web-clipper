# Changelog

All notable changes to Markdown Web Clipper. Versions follow
[semantic versioning](https://semver.org/); dates are when the version was
built.

## Unreleased

### Changed

- The bundled Obsidian Web Clipper is updated from 1.7.1 to 1.8.6.

## 0.13.1 — 2026-12-02

### Added

- Settings sync now works both ways: changes made in the app's clipper
  (templates, vaults, options) are written back to the settings file. If the
  file changed elsewhere in the meantime, the file wins.

## 0.13.0 — 2026-12-01

The first public release. The app behaves as in 0.12.0; the work is under the
hood.

### Changed

- The app is now written entirely in Kotlin (was Java), organised into feature
  packages (`browser`, `extension`, `history`, `obsidian`, `settings`).
- `MainActivity` (about 3,500 lines) was split into focused components:
  `PageSessionController` (the page's Gecko session and its callbacks),
  `ClipViewController` (the clipper popup), `PageState` (the page's history
  binding and clip contexts), `BrowserChrome`, `ClipperBridge` with typed
  messages, `SaveHandoffController`, `StorageAccessController`,
  `FileTransferController`, `HomeScreen` and `PageMenu`.
- App-wide objects live in an `AppContainer` with one shared, bounded thread
  pool. This replaces per-activity executors that were never shut down.
- Downloads stream through a cache file instead of a 20 MB in-memory buffer,
  and are written off the main thread.
- Release builds are shrunk with R8 and signed from environment variables;
  Gradle names the APKs `md-clip-<version>-<abi>-<type>.apk`.
- Dependency versions live in a Gradle version catalog; Kotlin is formatted
  with ktlint through Spotless.

### Added

- GitHub Actions: build, lint and tests on every push and pull request;
  signed release APKs for version tags. Dependabot.
- Unit tests for clip contexts, page state, the clipper message protocol and
  the serial executor (149 tests in total).
- MIT license, architecture documentation, contribution and security guides.

### Fixed

- Several leftover hardcoded messages are now string resources, and the
  settings theme switch no longer uses an API deprecated in Android 16.

## 0.12.0 — 2026-11-23 to 2026-11-25

- Page tool row with **Reader**, **Highlight** and the **Clip/Page** pill.
- Site icons in history; **Open note** pill.
- Page menu: open in the default browser, share or copy the link.
- Optional sync of the clipper's settings with an "Export all settings" file,
  for example in the vault, or a new settings file created by the app.
- Settings regrouped into **Web Clipper** and **This app**; deep links into the
  clipper's own settings sections.
- Reading view and highlighter polish: Aa menu, highlighter bar with count,
  clear and undo, highlighting kept across the reading view.
- Clip view fitted to phones (Add to Obsidian ▾ menu anchored at the bottom).

## 0.11.0 — 2026-11-23

- Reader and highlighter return to the page; new tabs work; setting to open
  the clip view automatically.
- Back bar above the clipper's settings page.

## 0.10.0 – 0.10.3 — 2026-11-23

- Redesigned toolbar, history, home page and settings.
- Highlighter fixed (the background script no longer crashes on Android).
- A typed or pasted address with no website behind it is reported.

## 0.9.0 — 2026-11-23

- Home button; the address bar's paste button shows only while editing.

## 0.8.0 — 2026-11-23

- Launcher renamed to **Web Clipper**; history explains notes that are missing
  from the vault.

## 0.7.0 – 0.7.2 — 2026-11-18 to 2026-11-21

- Web dialogs (`alert`, `confirm`, `<select>`), file inputs and downloads.
- The page progress bar hides once loading finishes.
- Warning before clipping into a vault that doesn't exist.

## 0.6.0 – 0.6.2 — 2026-11-18

- Renamed to **Markdown Web Clipper** with a new icon. The application ID
  became `dev.huju.mdclip` and the extension ID `md-clip@huju.dev`.
- The clipper's own settings page opens inside the app.

## 0.5.0 — 2026-11-18

- Paste-link button; the vault is rechecked for clipped notes.
- History sorted by latest activity.
- Vault folder check: a clip counts as saved when its note appears in the
  vault, since Obsidian's callback is not reliable.
- Warning when Obsidian never confirms a clip.

## 0.4.0 — 2026-08-31

- Firefox-style bottom toolbar and app settings (System, Light and Dark
  themes, About page).

## 0.3.0 – 0.3.1 — 2026-08-28 to 2026-08-31

- Clip history with received → sent → saved states and Obsidian's
  `x-success` callback.
- Robust recovery from killed or blank Gecko sessions.
- Notes can be opened from history immediately after sending.

## 0.2.0 — 2026-08-27

- Fixed the clip lifecycle: a new clip no longer inherits the previous page's
  title.

## 0.1.0 — 2026-07-26

- First MVP: an Android share target that runs the Obsidian Web Clipper
  extension in GeckoView and hands its save to Obsidian.
- Fixed a startup crash where every Gecko child process started its own
  runtime.
