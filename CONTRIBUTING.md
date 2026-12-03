# Contributing

Thanks for your interest! Issues and pull requests are welcome.

## Getting set up

You need JDK 17 or newer, Node.js 22 and an Android SDK. Android Studio
provides the SDK. Otherwise run `./scripts/bootstrap-android.sh`, which
downloads a pinned JDK, SDK and Gradle into the project.

```bash
git clone --recurse-submodules https://github.com/hujuDev/md-web-clipper.git
cd md-web-clipper
./scripts/prepare-extension.sh   # builds the bundled Web Clipper extension
./scripts/build-debug.sh         # lint, unit tests, debug APKs
```

## Making a change

- Keep pull requests focused: one change, with a commit message that says why.
- Run `./gradlew spotlessApply` before committing; CI checks formatting with
  ktlint.
- Add or update unit tests for logic changes. Decisions belong in plain Kotlin
  classes with injected clocks, storage and schedulers, so they can be tested
  on the JVM (see `app/src/test`).
- Check interaction changes on a device or emulator:
  `./scripts/smoke-adb.sh --serial <device> --apk <apk>` runs the launch and
  share regression checks. For changes to the clip flow, also go through
  this by hand:

  1. Install the APK and make sure Obsidian has a vault open.
  2. Share article A to **Web Clipper**, tap **Add to Obsidian**, then return to
     the app. The page comes back without a black screen.
  3. Pull down to refresh, then switch back to the clip view.
  4. Edit the address and confirm the keyboard's Go action opens the new URL.
  5. Open **History**: article A goes from **Sent** to **Saved**, and
     **Open note** opens the exact note.
  6. Paste article B, clip it, and confirm the note has article B's title and
     content, not article A's.
  7. Clip article B again. History keeps both attempts, and each opens its own
     duplicate-suffixed note.
  8. Delete a history entry and confirm its note is untouched. Try the System,
     Light and Dark themes, and check **Settings → About**.
- Changes to the extension go through `extension/` (the Android bridge and the
  build-time patches in `extension/android-source-loader.cjs`), never through
  edits to the pinned `upstream/obsidian-clipper` submodule.

## Architecture

[`docs/architecture.md`](docs/architecture.md) explains the components and
the clip flow; [`docs/engineering-notes.md`](docs/engineering-notes.md)
records the root causes behind the less obvious decisions.

## Code of conduct

Be kind and assume good intent.
