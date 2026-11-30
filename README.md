# Markdown Web Clipper

**The Obsidian Web Clipper, on Android.** Share any link to *Web Clipper* and
clip the page into your Obsidian vault as Markdown, with the same templates,
properties, highlighter and reading view as the browser extension.

[![Build](https://github.com/hujuDev/md-web-clipper/actions/workflows/build.yml/badge.svg)](https://github.com/hujuDev/md-web-clipper/actions/workflows/build.yml)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-100%25-7F52FF)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

<p align="center">
  <img src="docs/images/home.png" width="19%" alt="Home screen with recent clips">
  <img src="docs/images/clip-view.png" width="19%" alt="The Web Clipper's clip view for a Wikipedia article">
  <img src="docs/images/reading-view.png" width="19%" alt="Reading view with the Reader, Highlight and Clip buttons">
  <img src="docs/images/history.png" width="19%" alt="History with sent and saved clips">
  <img src="docs/images/settings.png" width="19%" alt="Settings">
</p>

The official Obsidian Web Clipper is a desktop browser extension, and mobile
browsers don't run it. This app runs the real extension inside
[GeckoView](https://mozilla.github.io/geckoview/), Firefox's browser engine for
Android apps, and hands its save links to the Obsidian app. Nothing is
reimplemented: templates, the interpreter and the extension's settings behave
as they do on the desktop.

> Unofficial. Not affiliated with or endorsed by Obsidian.

## Features

- **Share to clip.** Share a link from any app, or paste one. The page loads
  and the clip view opens on its own.
- **The full clipper.** Templates, properties, the highlighter and the reading
  view, from the upstream extension.
- **Knows when a clip arrived.** Obsidian doesn't always confirm a save, so the
  app can also watch the vault folder (read-only, with your permission) and
  marks a clip as saved once its note appears. It warns before you clip into
  a vault name that doesn't exist.
- **History.** Every clip with its status (shared, sent, saved, removed),
  **Open note** straight into Obsidian, and site icons fetched from the sites
  themselves. History holds URLs and titles, never clipped content, and is
  excluded from backups.
- **Settings sync.** Optionally follow an "Export all settings" file, for
  example in your vault, so the phone uses the same templates as your desktop.
- **A small browser around it.** Address bar, pull to refresh, reader and
  highlighter buttons, open in your default browser, light and dark themes.

## How it works

```mermaid
flowchart LR
    Share([Shared link]) --> App
    subgraph App[Markdown Web Clipper]
        direction TB
        Page[Page in GeckoView] --> Ext[Obsidian Web Clipper<br/>WebExtension]
        Ext -- "obsidian://new…" --> Handoff[Save handoff]
    end
    Handoff -- "VIEW intent + x-success" --> Obsidian[(Obsidian)]
    Obsidian -. "callback, or note appears in the vault" .-> App
```

The extension is built from a pinned
[upstream submodule](https://github.com/obsidianmd/obsidian-clipper) at build
time. A webpack loader appends a small Android bridge
([`extension/android-bridge.ts`](extension/android-bridge.ts)) that talks to the
app over a native messaging port, plus a few patches for phone screens. See
[docs/architecture.md](docs/architecture.md) for the components and the full
clip flow.

## Engineering highlights

- **Race-free asynchronous callbacks.** Gecko and extension callbacks can
  arrive after the user has moved on. Every callback carries the navigation
  generation and document revision it belongs to (`ClipContext`), and a
  small state machine (`ClipNavigationCoordinator`) decides when the clip view
  may open. Stale work is dropped instead of leaking one page's title into the
  next clip.
- **Self-healing rendering.** GeckoView can close a session or lose its painted
  surface (process kills, returning from Obsidian). The app detects both and
  rebuilds the page session instead of showing a black screen
  ([engineering notes](docs/engineering-notes.md)).
- **Gesture ownership.** Pull-to-refresh uses Gecko's asynchronous input
  results, so scrolling inside page elements is never hijacked
  (`GeckoPullRefreshGate`).
- **Tested core.** Decisions live in plain Kotlin classes with injected clocks,
  storage and schedulers: URL parsing, Obsidian URIs, history lifecycle and its
  versioned persistence, navigation readiness, gesture ownership and vault
  presence. 140 JVM unit tests cover them, and an adb smoke suite covers launch
  and share on a real device.
- **Careful with your data.** History is bounded, content-free and excluded
  from backups. Vault access is read-only through the Storage Access
  Framework, and site icons come from the sites themselves, not a third-party
  icon service.

## Install

Download the APK for your phone (`arm64-v8a` for almost every phone) from
[Releases](https://github.com/hujuDev/md-web-clipper/releases) and open it.
Android asks you to allow installs from your browser or file manager. You need
Android 8.0 or newer and the [Obsidian app](https://obsidian.md/mobile).

Optional: in **Settings → Obsidian vault**, pick your vault folder (or the
folder that holds your vaults) so the app can confirm saves and check vault
names.

## Build

You need JDK 17 or newer, Node.js 22 and the Android SDK (Android Studio's is
fine; set `ANDROID_HOME`). Alternatively, `./scripts/bootstrap-android.sh`
downloads a pinned JDK, SDK and Gradle into the project.

```bash
git clone --recurse-submodules https://github.com/hujuDev/md-web-clipper.git
cd md-web-clipper
./scripts/prepare-extension.sh   # build the bundled extension from upstream
./scripts/build-debug.sh         # lint, unit tests and debug APKs
```

`build-debug.sh` produces `md-clip-<version>-arm64-debug.apk` for phones and
`…-x86_64-debug.apk` for emulators. For a release build, run
`./gradlew assembleRelease`: it is shrunk with R8 and signed when
`MDCLIP_KEYSTORE_FILE`, `MDCLIP_KEYSTORE_PASSWORD`, `MDCLIP_KEY_ALIAS` and
`MDCLIP_KEY_PASSWORD` are set. Tagged versions are built and signed by
[GitHub Actions](.github/workflows/release.yml).

### Testing

```bash
./gradlew testDebugUnitTest      # JVM unit tests
./gradlew spotlessCheck          # ktlint formatting
./scripts/smoke-adb.sh --serial <device> --apk md-clip-<version>-arm64-debug.apk
```

The smoke suite installs the APK and checks a plain launch, a cold share and a
second share delivered to the running app, keeping logs under `diagnostics/`.

<details>
<summary>Manual check on a device</summary>

1. Install the APK and make sure Obsidian has a vault open.
2. Share article A to **Web Clipper**, tap **Add to Obsidian**, then return to
   the app. The page comes back without a black screen.
3. Pull down to refresh, then switch back to the clip view.
4. Edit the address and confirm the keyboard's Go action opens the new URL.
5. Open **History**: article A goes from **Sent** to **Saved**, and
   **Open note** opens the exact note.
6. Paste article B, clip it, and confirm the note has article B's title and
   content, not article A's.
7. Clip article B again. History keeps both attempts, and each opens its own
   duplicate-suffixed note.
8. Delete a history entry and confirm its note is untouched. Try the System,
   Light and Dark themes, and check **Settings → About**.

</details>

## Limitations

- The first launch is slower while Gecko and the extension start up.
- GeckoView makes the APK large (about 200 MB per ABI before compression).
- Obsidian's `x-success` callback doesn't arrive on every version. Without a
  granted vault folder, clips then stay **Sent** instead of **Saved**.
- Notes renamed or moved in Obsidian can't be opened from history any more;
  with a vault folder granted, history shows them as removed.

## Project identifiers

The launcher label is **Web Clipper**, the application ID `dev.huju.mdclip`
and the bundled extension's ID `md-clip@huju.dev` (both since 0.6.0). Changing
either breaks in-place upgrades.

## Credits and license

[MIT](LICENSE) © 2026 huju.

The bundled extension is built from the
[Obsidian Web Clipper](https://github.com/obsidianmd/obsidian-clipper) (MIT,
© 2024 Obsidian). The app icon combines the public-domain
[Markdown mark](https://github.com/dcurtis/markdown-mark) with a browser window
and a paper clip. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for all
third-party components.
