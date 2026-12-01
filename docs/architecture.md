# Architecture

Markdown Web Clipper is a single-activity Android app. It hosts the
[Obsidian Web Clipper](https://github.com/obsidianmd/obsidian-clipper) browser
extension, unmodified apart from a small Android bridge, inside
[GeckoView](https://mozilla.github.io/geckoview/) (Firefox's engine for Android
apps), and hands the extension's `obsidian://` save links to the Obsidian app.

## The clip flow

```mermaid
sequenceDiagram
    actor User
    participant App as MainActivity
    participant Page as Page GeckoSession
    participant Clipper as Clipper popup (WebExtension)
    participant Handoff as SaveHandoffController
    participant Obsidian

    User->>App: Share a link (ACTION_SEND)
    App->>App: Record a history entry (received)
    App->>Page: Load the URL in a fresh session
    Page-->>App: Page loaded and painted
    App->>Clipper: Click the extension's browser action
    Clipper-->>App: Popup session (shown as the clip view)
    User->>Clipper: Add to Obsidian
    Clipper->>App: Navigate to obsidian://new?...
    App->>Handoff: Save link + clip context
    Handoff->>Handoff: Vault name check, duplicate guard
    Handoff->>Obsidian: VIEW obsidian://new?...&x-success=dev.huju.mdclip://clip-saved/<id>
    Handoff->>App: History entry → sent
    Obsidian-->>App: x-success callback, or the note appears in the vault
    App->>App: History entry → saved
```

Every Gecko callback carries the navigation generation and document revision
it was created for (`ClipContext`); callbacks for a page that has since been
replaced are ignored. This is what keeps one clip's title or popup from
leaking into the next.

## Components

```mermaid
flowchart LR
    subgraph root["dev.huju.mdclip"]
        App[ClipperApplication]
        Container[AppContainer]
        Main[MainActivity]
        Callback[ClipSavedCallbackActivity]
    end
    subgraph browser
        Chrome[BrowserChrome]
        Sessions[PageSessionController]
        ClipView[ClipViewController]
        Page[PageState]
        Nav[ClipNavigationCoordinator]
        Files[FileTransferController]
        Home[HomeScreen / HomePage]
        Prompts[WebPrompts]
    end
    subgraph extension
        Bridge[ClipperBridge]
    end
    subgraph obsidian
        Handoff[SaveHandoffController]
        Presence[NotePresenceTracker]
        Target[ObsidianNoteTarget]
    end
    subgraph history
        Repo[ClipHistoryRepository]
        Panel[HistoryPanel]
        Icons[FaviconStore]
    end
    subgraph settings
        SettingsPanel
        Sync[SettingsFileSync]
        Storage[StorageAccessController]
    end

    App --> Container
    Container --> Repo & Presence & Icons
    Main --> Chrome & Sessions & ClipView & Page & Nav & Files & Home & Prompts
    ClipView --> Page
    Main --> Bridge & Handoff & Panel & SettingsPanel & Sync & Storage
    Handoff --> Target & Presence & Repo
    Callback --> Repo
    Sync --> Bridge
```

| Package | Responsibility |
| --- | --- |
| root | `ClipperApplication` (one `GeckoRuntime` per process, created only in the main process), `AppContainer` (app-wide history, presence tracker, icon store and a shared thread pool), `MainActivity` (reacting to page events, wiring the helpers to Gecko and the activity lifecycle) and `ClipSavedCallbackActivity` (Obsidian's `x-success` callback). |
| `browser` | The native chrome around the page, the page's Gecko session and the filtering of its callbacks, the clip view (the clipper popup and the extension pages shown in its place), the current page's history binding and clip contexts, pull-to-refresh coordination with Gecko, the navigation/readiness state machine, page loads and their history behaviour, file inputs and downloads, web dialogs, the home page. |
| `extension` | `ClipperBridge`: typed messages over the native port to the extension's Android bridge (`extension/android-bridge.ts`). |
| `obsidian` | Obsidian URIs and callbacks, the save handoff, and checking clipped notes against the vault folder the user granted. |
| `history` | The clip history model, its versioned persistence, the history screen and site icons. |
| `settings` | App preferences, the settings screen, and syncing the clipper's settings with an exported settings file. |
| `ui`, `util` | Small view builders, the log tag, and a serial executor lane. |

## Design decisions

- **The real extension, not a port.** The upstream extension is built from a
  pinned git submodule (`upstream/obsidian-clipper`) with a webpack loader that
  appends the Android bridge and a few compatibility patches
  (`extension/android-source-loader.cjs`). Upstream improvements arrive by
  moving the submodule.
- **Fresh sessions per page.** Each shared, typed or reopened URL gets a new
  `GeckoSession`. Reusing one carried stale extension state (titles, open
  popups) between clips. See [engineering notes](engineering-notes.md).
- **Save confirmation without trusting the callback.** Obsidian's
  `x-success` callback is not delivered on every version, so a clip also
  counts as saved when the vault folder (granted read-only through the
  Storage Access Framework) holds a note written after the clip was sent.
- **Testable core.** Everything that decides something (URL parsing, Obsidian
  URIs, history lifecycle and persistence, navigation readiness, gesture
  ownership, presence resolution) is plain Kotlin with injected clocks, storage
  and schedulers, covered by JVM unit tests. Android and Gecko glue stays thin.
- **No content in history.** History stores URLs, titles and content-free note
  targets, never the clipped Markdown, and is excluded from backups.

## Project identifiers

The launcher label is **Web Clipper**, the application ID `dev.huju.mdclip`
and the bundled extension's ID `md-clip@huju.dev` (both since 0.6.0). Changing
either breaks in-place upgrades.
