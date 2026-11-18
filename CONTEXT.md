# Markdown Web Clipper domain context

Markdown Web Clipper is an Android share target that hosts a rebranded Firefox
WebExtension in GeckoView.

Its launcher label is MD Web Clipper. The Android package and Java namespace are
`dev.huju.mdclip` and the WebExtension ID is `md-clip@huju.dev` (renamed from
the `geckoclipper`/`gecko-clipper` identifiers in 0.6.0). The local checkout
path still says `gecko-clipper-mvp`; it is not part of the product.

## Terms

- **page session** — the primary `GeckoSession` that loads the shared web page.
- **popup session** — the secondary `GeckoSession` used for the extension's
  browser-action popup.
- **bundled clipper** — the generated, rebranded Firefox WebExtension stored in
  Android assets.
- **auto-clip** — opening the bundled clipper after a shared page and its
  extension action are both ready.
- **Website surface** — the primary page preview selected by the toolbar's
  single surface-toggle button.
- **Clip surface** — the retained secondary popup session selected by the same
  toolbar button; its icon always indicates the surface that will open next.
- **repaint recovery** — replacement of the page session when a previously
  painted Gecko surface is lost and does not repaint after returning to the
  foreground.
- **save handoff** — interception of an `obsidian:` URI and delegation to the
  installed Android app registered for that scheme.
- **history entry** — an app-private record created when a web URL is shared
  with or opened in Markdown Web Clipper, then advanced as its save handoff is
  launched and confirmed; one entry or the complete local history can be
  deleted without affecting Obsidian notes.
- **app theme** — the native UI's System, Light, or Dark appearance. System is
  the default and follows Android configuration changes automatically.
- **history reopen** — loading a history entry's source page without recording
  another receipt; the existing entry remains bound to that page until a new
  share, typed/external navigation, or repeat save creates another attempt.
- **note target** — the sanitized Obsidian vault and note path retained from a
  save handoff or its success callback; clip content is never stored in native
  history.
