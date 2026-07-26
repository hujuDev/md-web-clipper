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

The Android app and bundled extension compile successfully. The generated
ARM64 APK:

- passes Android lint with zero errors;
- passes all five share URL parser tests;
- is zip-aligned and verifies with the Android debug signature;
- contains the rebranded extension manifest and upstream MIT license; and
- declares the expected `ACTION_SEND text/plain`, HTTP(S), and `obsidian:`
  integration metadata.

No Android device is connected to this build host, so the final interactive
clip/save handoff remains pending on-device verification.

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
