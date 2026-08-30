# Markdown Clipper domain context

Markdown Clipper is an Android share target that hosts a rebranded Firefox
WebExtension in GeckoView.

The Android package, Java namespace, WebExtension ID, asset directory, and
repository path retain their original `geckoclipper`/`gecko-clipper` values for
upgrade, profile-state, and checkout compatibility. They are implementation
identifiers, not the product name.

## Terms

- **page session** — the primary `GeckoSession` that loads the shared web page.
- **popup session** — the secondary `GeckoSession` used for the extension's
  browser-action popup.
- **bundled clipper** — the generated, rebranded Firefox WebExtension stored in
  Android assets.
- **auto-clip** — opening the bundled clipper after a shared page and its
  extension action are both ready.
- **Website surface** — the primary page preview selected by the Website half
  of the persistent native screen switch.
- **Clip surface** — the retained secondary popup session selected by the Clip
  half of the persistent native screen switch.
- **repaint recovery** — replacement of the page session when a previously
  painted Gecko surface is lost and does not repaint after returning to the
  foreground.
- **save handoff** — interception of an `obsidian:` URI and delegation to the
  installed Android app registered for that scheme.
- **history entry** — an app-private record created when a web URL is shared
  with or opened in Markdown Clipper, then advanced as its save handoff is
  launched and confirmed.
- **history reopen** — loading a history entry's source page without recording
  another receipt; the existing entry remains bound to that page until a new
  share, typed/external navigation, or repeat save creates another attempt.
- **note target** — the sanitized Obsidian vault and note path retained from a
  save handoff or its success callback; clip content is never stored in native
  history.
