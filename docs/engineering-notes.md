# Engineering notes

How the app came together: the original feasibility question, and the
root causes behind the less obvious design decisions.

## Integration findings

Question: can a native Android share target run the Firefox Obsidian Web
Clipper inside GeckoView, open its real browser-action popup, and hand the
result to Obsidian?

### Intended proof

- `WebExtensionController.ensureBuiltIn` accepts the generated Firefox bundle.
- The content script sees the page loaded from the shared URL.
- `WebExtension.Action.click()` triggers `onTogglePopup`/`onOpenPopup`.
- Gecko loads `popup.html` into the GeckoSession supplied by the app.
- The clipper's `browser.tabs.update(..., {url: "obsidian:..."})` reaches the
  session tab/navigation delegates.
- Android successfully launches the installed Obsidian app.

### Verdict

The Android app and bundled extension compile successfully. Both ABI APKs:

- pass Android lint with zero errors;
- pass all Android unit tests, including navigation generation, killed-session
  recovery, paint reset, background pause, and delayed popup cancellation;
- package a Defuddle reliability wrapper whose sync and async extraction tests
  cover stale titles without overriding legitimate cross-site canonicals;
- are zip-aligned and verify with the Android debug signature;
- contain the rebranded extension, English locale, and upstream MIT license;
- declare the expected `ACTION_SEND text/plain`, HTTP(S), and `obsidian:`
  integration metadata.

An earlier build was verified on an API 36.1 x86_64 emulator for:

- launcher cold start remains alive beyond the original crash interval;
- a cold `ACTION_SEND` for `https://example.com/` loads the page and opens the
  real clipper popup;
- a second `ACTION_SEND` for `https://example.org/` reaches the same
  `singleTask` activity and opens an updated popup; and
- the three-scenario `scripts/smoke-adb.sh` regression suite passes with empty
  crash buffers.

The lifecycle/title fixes pass deterministic local regressions, lint, and both
ABI builds. Their session recovery and history flow were subsequently exercised
on physical devices with Obsidian; interaction changes are still checked on a
device with `scripts/smoke-adb.sh`.

## Native history design

History records a separate, bounded attempt for each received URL and each
repeat save. Its lifecycle is received → sent → saved. The sent transition is
written only after Android launches the official `md.obsidian` package. A
normal new-note request immediately exposes its sanitized, content-free
`obsidian://open` target as **Open note**; that target is provisional because
Obsidian may add a duplicate-name suffix. The saved transition replaces it
with the exact target returned by Obsidian's `x-success` callback. Daily-note
requests remain unavailable until that callback because their filename cannot
be predicted.

The callback activity shares one process-wide repository with the main
activity, starts without warming Gecko, and cannot promote an entry that was
never sent. History stores bounded URLs, titles, and sanitized note targets in
app-private preferences, never Markdown content, and excludes that preference
from Android backup and device transfer.

History's **Open page** action explicitly reuses the selected entry instead of
recording another receipt. If that entry was already sent, a new attempt is
created only when the reopened page is actually clipped again. Individual
entries can be deleted through their card action; deletion changes native
history only and never sends a delete request to Obsidian.

## Black return and stale-title diagnosis

The August 2026 screenshot with the single Back / URL / Go / Clip row and
“Loading shared URL…” status was fingerprinted to the original MVP APK. That
literal and layout do not exist in the hardened builds. Version 0.3 used an
unmistakable Website / Clip switch. Version 0.4 replaces it with a Firefox-style
bottom toolbar and moves its version identifier to Settings → About.

GeckoView closes a `GeckoSession` before delivering content-process
`onKill`/`onCrash`. The previous empty content delegate therefore left the
closed session attached: its surface was black, and loading another URL into it
could not recover. The app now covers that state, recreates the page session,
and reloads its last URL. Page and popup rendering are also deactivated while
backgrounded, and the popup is synchronously detached before the Obsidian
handoff.

An open session is not proof that its compositor still has valid painted
content. A successful Obsidian handoff therefore marks the page for mandatory
fresh-session recovery. Separately, a 2.5-second foreground watchdog is armed
when a previously painted document reports `onPaintStatusReset`; a missing
replacement paint triggers the same fresh-session recovery. Initial slow loads
do not arm this watchdog, avoiding reload loops.

Website pull-to-refresh uses AndroidX `SwipeRefreshLayout` plus GeckoView's
`InputResultDetail`, rather than top-level scroll position. The gate checks the
touched scroll container, overscroll permissions, Gecko/content ownership,
initial gesture direction, and asynchronous gesture identity before allowing
the parent to intercept.

The old clip title could cross into a new clip through same-tab WebExtension
state, an uncancelled delayed popup open, or dynamic head metadata that still
described the prior URL while the body had changed. Top-level clips now use
fresh sessions, asynchronous callbacks are tied to a navigation generation,
each page start advances a document revision so even same-URL reload callbacks
are rejected, and the bundled extractor applies a conservative same-site
metadata guard.

## Startup crash root cause

Android creates the custom `Application` in every package process, including
GeckoView's crash-helper, GPU, and content service processes.
`ClipperApplication.onCreate()` originally created and warmed a full
`GeckoRuntime` unconditionally. Each Gecko child therefore started another
runtime and preloaded another content process, recursively growing the process
tree until the foreground app was killed with signal 9. This produced the
reported delayed disappearance without a Java exception or Android crash
buffer entry.

`ClipperApplication` now initializes the shared runtime only in the main app
process. Gecko-owned child processes log that runtime initialization was
skipped.

## Android asset packaging note

Android's default asset ignore pattern contains `<dir>_*`, which silently
removed the WebExtension's required `_locales` directory. Once startup was
stable, Gecko exposed this as an `NS_ERROR_FILE_NOT_FOUND` for
`_locales/en/messages.json` and rejected the extension as invalid.

The app overrides only that default rule while retaining the other standard
asset exclusions. `scripts/build-debug.sh` now fails unless the English locale
is present in both assembled APKs.

## Upstream build note

At pinned commit `04f454da835eba4aaccdfe5dc599b56d0558527f`, upstream's
`package-lock.json` disagrees with its `package.json` about several
`@emnapi/*` transitive packages, so `npm ci` refuses it. The repository keeps a
corrected copy, `extension/upstream-package-lock.json` (the upstream lockfile
with only those entries re-resolved). `scripts/prepare-extension.sh` installs
from it with `npm ci` and then restores upstream's file, so extension builds
are reproducible and the submodule stays untouched. Regenerate it with
`npm install --package-lock-only` in the submodule after moving the pin.
Upstream's Webpack configuration imports `terser-webpack-plugin`, which is in
the lockfile (5.4.0) but not in `package.json`; `npm ci` installs it anyway.

The current dependency graph also reports six WebExtension listener return-type
errors even though those listeners are valid at runtime. The local Webpack
wrapper enables `ts-loader`'s `transpileOnly` mode for this vendoring build. It
does not modify the pinned upstream source.
