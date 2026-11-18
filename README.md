# Markdown Web Clipper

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

- Every successful Obsidian handoff invalidates the old render surface. On
  return, the app creates a fresh page session and reloads the committed URL
  instead of trusting a nominally open but possibly black Gecko surface.
- A foreground repaint watchdog also replaces a session if Gecko reports that
  its paint was lost but never produces a new first paint.
- Each shared or typed top-level URL gets a fresh page session. Delayed popup
  work and WebExtension actions are generation-scoped so one clip cannot leak
  into the next.
- Dynamic pages with demonstrably stale same-site URL/title metadata fall back
  to the current visible heading. Extraction tests cover sync and async paths,
  identity queries, hash routes, tracking parameters, and canonical mirrors.
- Loading, recovery, and failure states now cover the browser surface and offer
  an explicit retry path.

## Website and Clip screens

- A Firefox-style bottom toolbar contains one Website/Clip icon toggle, the
  address field, History, and Settings. The toggle icon indicates the surface
  that will open next. Press Go on the Android keyboard to submit an address.
- Switching to Website keeps an open clip draft alive; switching back to Clip
  restores it immediately. Refreshing, navigating to a new URL, or completing
  an Obsidian handoff discards that old draft.
- Pull down from the top of the Website screen to refresh the committed page.
- Pull-to-refresh consults Gecko's touched scroll container and touch ownership,
  so nested scrollers and website-handled gestures are not intercepted.
- Settings offers System default, Light, and Dark themes. System is the initial
  choice and follows Android automatically. App name and version live on the
  nested About page instead of taking space on the browser screen.

## Clip history

- Every valid shared, externally opened, or pasted web URL gets a local history
  entry. Reopening an existing card with **Open page** reuses that entry.
- Entries distinguish pages merely received by the app, save handoffs sent to
  Obsidian, and saves confirmed by Obsidian.
- A normal sent note can be opened immediately using its requested filename.
  Obsidian's success callback later replaces that provisional target with the
  exact created file, including any duplicate-name suffix. Daily notes still
  wait for that callback because their dated filename cannot be predicted.
- Each repeat clip gets a separate attempt. Saved entries retain a content-free
  `obsidian://open` target; renaming or moving the note can make it stale.
- History is app-private, newest first, bounded to the latest 100 entries, and
  supports deleting one entry or clearing everything without affecting any
  Obsidian notes. Its preference file is excluded from Android cloud backup
  and device transfer.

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
md-clip-0.6.0-arm64-debug.apk
md-clip-0.6.0-x86_64-debug.apk
```

These APKs are debug-signed and intended for local testing only.

With USB debugging enabled, install it with:

```bash
./.android-sdk/platform-tools/adb install -r \
  md-clip-0.6.0-arm64-debug.apk
```

## Test on a device

1. Install the APK and ensure Obsidian has a vault open.
2. Share article A and choose **Clip with MD Web Clipper**.
3. Use the toolbar surface toggle, tap **Add to Obsidian**, then return to
   Markdown Web Clipper.
4. Confirm the app briefly restores article A and never leaves a black surface.
   Pull down from the top to refresh, then switch back to Clip.
5. Edit the address and confirm the keyboard's Go action opens the new URL.
6. Open **History** and confirm article A advances from **Sent to Obsidian** to
   **Saved in Obsidian**. Confirm **Open note** is already available while sent
   and still opens the exact note after confirmation. Confirm **Open page**
   does not add another history row.
7. Paste or share article B, clip it, and save it to Obsidian.
8. Confirm the new note has article B's title and article B's content—not
   article A's title with a duplicate suffix.
9. Clip article B a second time and confirm History keeps both save attempts
   and opens the correct duplicate-suffixed note for each one.
10. Delete one History card and confirm its Obsidian note is untouched. Check
    Settings → Theme in System, Light, and Dark, then verify the app name and
    version under Settings → About.

For authenticated sites, log in inside Markdown Web Clipper once. Cookies and
extension storage persist in the app's Gecko profile.

For repeatable launch and share regression checks, pass an explicit target and
the matching ABI APK:

```bash
./scripts/smoke-adb.sh \
  --serial emulator-5554 \
  --apk md-clip-0.6.0-x86_64-debug.apk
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
- Launch and consecutive-share behavior was verified on an API 36.1 x86_64
  emulator. Version 0.3's session recovery and history flow were also exercised
  on a physical Samsung device. New changes still require the matching device
  checks above after each build.
- Play Store production hardening, automated UI tests, a full accessibility
  audit, and release signing are out of scope for this spike.

## Compatibility identifiers

The product name is **Markdown Web Clipper**; the launcher label is
**MD Web Clipper**. Since 0.6.0 the Android application ID and Java package are
`dev.huju.mdclip`, the built-in WebExtension ID is `md-clip@huju.dev`, and the
bundled extension lives in `app/src/main/assets/extensions/md-clip`. Builds
before 0.6.0 used `dev.huju.geckoclipper` and `gecko-clipper-mvp@huju.local`;
they install as a separate app and do not share clip history or extension
state with 0.6.0. Keep these identifiers stable from now on: changing them
breaks in-place upgrades.

The launcher icon combines the public-domain (CC0)
[Markdown mark](https://github.com/dcurtis/markdown-mark) with a browser
window and a paper clip. It is an adaptive icon with a monochrome layer for
Android 13 themed icons.

## Upstream

`upstream/obsidian-clipper` is pinned source from
<https://github.com/obsidianmd/obsidian-clipper>. The generated extension
contains the upstream MIT license.
