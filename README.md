# Markdown Clipper

An Android integration spike that makes a rebranded build of the open-source
Obsidian Web Clipper available as an Android share target.

Requires Android 8.0 (API 26) or newer.

## MVP flow

1. Android receives `ACTION_SEND` with `text/plain`.
2. The first HTTP(S) URL is loaded in a persistent GeckoView profile.
3. A bundled Firefox WebExtension runs against the real page DOM.
4. Its browser-action popup opens in a second GeckoSession.
5. `obsidian:` navigation is intercepted and handed to Android.

This is intentionally an MVP. It is not affiliated with or endorsed by
Obsidian.

## Reliability hardening

- A Gecko page process that is killed while Obsidian is in front is detected,
  recreated, and reloaded instead of leaving a dead black surface.
- Each shared or typed top-level URL gets a fresh page session. Delayed popup
  work and WebExtension actions are generation-scoped so one clip cannot leak
  into the next.
- Dynamic pages with demonstrably stale same-site URL/title metadata fall back
  to the current visible heading. Extraction tests cover sync and async paths,
  identity queries, hash routes, tracking parameters, and canonical mirrors.
- Loading, recovery, and failure states now cover the browser surface and offer
  an explicit retry path.

## Build

Prerequisites:

- JDK 17 or newer
- Node.js 22+

Bootstrap the project-local JDK, pinned Android SDK, and Gradle wrapper:

```bash
./scripts/bootstrap-android.sh
```

Prepare the pinned Firefox extension:

```bash
./scripts/prepare-extension.sh
```

Build the APK:

```bash
./scripts/build-debug.sh
```

The build runs Android lint and unit tests, then produces separate APKs for a
physical ARM64 phone and an x86_64 emulator:

```text
markdown-clipper-0.1.0-arm64-debug.apk
markdown-clipper-0.1.0-x86_64-debug.apk
```

These APKs are debug-signed and intended for local testing only.

With USB debugging enabled, install it with:

```bash
./.android-sdk/platform-tools/adb install -r \
  markdown-clipper-0.1.0-arm64-debug.apk
```

## Test on a device

1. Install the APK and ensure Obsidian has a vault open.
2. Share article A and choose **Clip with Markdown Clipper**.
3. Tap **Add to Obsidian**, then return to Markdown Clipper.
4. Confirm the page is visible and the address bar's **Go** button still works.
5. Paste or share article B, clip it, and save it to Obsidian.
6. Confirm the new note has article B's title and article B's content—not
   article A's title with a duplicate suffix.

For authenticated sites, log in inside Markdown Clipper once. Cookies and
extension storage persist in the app's Gecko profile.

For repeatable launch and share regression checks, pass an explicit target and
the matching ABI APK:

```bash
./scripts/smoke-adb.sh \
  --serial emulator-5554 \
  --apk markdown-clipper-0.1.0-x86_64-debug.apk
```

The smoke suite installs the APK and checks plain launch, a cold URL share,
backgrounding with the popup open, and a second share delivered to the same
main process after return. It saves bounded logs under `diagnostics/`.

## Current constraints

- No polished prompt, permission, download, or file-picker delegates.
- New tabs and extension settings reuse the popup surface.
- The first run is slower because Gecko and the extension initialize.
- The extension is rebranded at build time; Obsidian-owned icon assets are
  removed.
- The earlier launch and consecutive-share baseline was verified on an API
  36.1 x86_64 emulator. The current session-recovery and title-isolation fixes
  pass local regression tests and Android lint, but their final
  Add-to-Obsidian return flow still needs the physical-device check above.
- Play Store production hardening, automated UI tests, accessibility review,
  and release signing are out of scope for this spike.

## Compatibility identifiers

The canonical product name is **Markdown Clipper**. The Android application ID
and Java package (`dev.huju.geckoclipper`), built-in WebExtension ID
(`gecko-clipper-mvp@huju.local`), asset directory, and Git checkout path retain
their original internal names. Keeping them stable preserves installed-app
upgrades, Gecko profile/extension state, and the existing server/laptop Git
relationship; they should change only as part of a deliberate migration.

## Upstream

`upstream/obsidian-clipper` is pinned source from
<https://github.com/obsidianmd/obsidian-clipper>. The generated extension
contains the upstream MIT license.
