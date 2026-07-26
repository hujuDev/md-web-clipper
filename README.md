# Gecko Clipper MVP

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
gecko-clipper-mvp-0.1.0-arm64-debug.apk
gecko-clipper-mvp-0.1.0-x86_64-debug.apk
```

These APKs are debug-signed and intended for local testing only.

With USB debugging enabled, install it with:

```bash
./.android-sdk/platform-tools/adb install -r \
  gecko-clipper-mvp-0.1.0-arm64-debug.apk
```

## Test on a device

1. Install the APK.
2. Ensure Obsidian is installed and has a vault open.
3. Share a public article URL from another Android app.
4. Choose **Clip with Gecko**.
5. Wait for the page and clipper popup to load.
6. Tap the clipper's save button.

For authenticated sites, log in inside Gecko Clipper once. Cookies and
extension storage persist in the app's Gecko profile.

For repeatable launch and share regression checks, pass an explicit target and
the matching ABI APK:

```bash
./scripts/smoke-adb.sh \
  --serial emulator-5554 \
  --apk gecko-clipper-mvp-0.1.0-x86_64-debug.apk
```

The smoke suite installs the APK and checks plain launch, a cold URL share, and
a second share delivered to the existing activity. It saves bounded logs under
`diagnostics/`.

## Current constraints

- No polished prompt, permission, download, or file-picker delegates.
- New tabs and extension settings reuse the popup surface.
- The first run is slower because Gecko and the extension initialize.
- The extension is rebranded at build time; Obsidian-owned icon assets are
  removed.
- Plain launch and consecutive URL-share popup flows are verified on an API
  36.1 x86_64 emulator. The final save handoff to an installed Obsidian app
  still needs a physical-device smoke test.
- Play Store production hardening, automated UI tests, accessibility review,
  and release signing are out of scope for this spike.

## Upstream

`upstream/obsidian-clipper` is pinned source from
<https://github.com/obsidianmd/obsidian-clipper>. The generated extension
contains the upstream MIT license.
