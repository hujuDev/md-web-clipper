# Gecko Clipper domain context

Gecko Clipper is an Android share target that hosts a rebranded Firefox
WebExtension in GeckoView.

## Terms

- **page session** — the primary `GeckoSession` that loads the shared web page.
- **popup session** — the secondary `GeckoSession` used for the extension's
  browser-action popup.
- **bundled clipper** — the generated, rebranded Firefox WebExtension stored in
  Android assets.
- **auto-clip** — opening the bundled clipper after a shared page and its
  extension action are both ready.
- **save handoff** — interception of an `obsidian:` URI and delegation to the
  installed Android app registered for that scheme.
