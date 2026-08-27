# Integration findings

Question: can a native Android share target run the Firefox Obsidian Web
Clipper inside GeckoView, open its real browser-action popup, and hand the
result to Obsidian?

## Intended proof

- `WebExtensionController.ensureBuiltIn` accepts the generated Firefox bundle.
- The content script sees the page loaded from the shared URL.
- `WebExtension.Action.click()` triggers `onTogglePopup`/`onOpenPopup`.
- Gecko loads `popup.html` into the GeckoSession supplied by the app.
- The clipper's `browser.tabs.update(..., {url: "obsidian:..."})` reaches the
  session tab/navigation delegates.
- Android successfully launches the installed Obsidian app.

## Verdict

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

The current lifecycle/title fixes pass deterministic local regressions, lint,
and both ABI builds. No Android target is attached to this build host, and the
emulator baseline does not have the user's Obsidian app and vault, so the exact
Add-to-Obsidian → return → second-title flow remains pending on a physical
device.

## Black return and stale-title diagnosis

GeckoView closes a `GeckoSession` before delivering content-process
`onKill`/`onCrash`. The previous empty content delegate therefore left the
closed session attached: its surface was black, and loading another URL into it
could not recover. The app now covers that state, recreates the page session,
and reloads its last URL. Page and popup rendering are also deactivated while
backgrounded, and the popup is synchronously detached before the Obsidian
handoff.

The old clip title could cross into a new clip through same-tab WebExtension
state, an uncancelled delayed popup open, or dynamic head metadata that still
described the prior URL while the body had changed. Top-level clips now use
fresh sessions, asynchronous callbacks are tied to a navigation generation,
and the bundled extractor applies a conservative same-site metadata guard.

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

At pinned commit `04f454da835eba4aaccdfe5dc599b56d0558527f`, `npm ci`
fails because `package.json` and `package-lock.json` disagree about several
`@emnapi/*` transitive packages. The preparation script therefore runs
`npm install --package-lock=false` so the upstream checkout and lockfile remain
unchanged. The checkout's Webpack configuration also imports
`terser-webpack-plugin`, which is present in the lockfile but absent from
`package.json`; the script installs the lockfile's `5.4.0` version without
saving it.

The current dependency graph also reports six WebExtension listener return-type
errors even though those listeners are valid at runtime. The local Webpack
wrapper enables `ts-loader`'s `transpileOnly` mode for this vendoring build. It
does not modify the pinned upstream source.
