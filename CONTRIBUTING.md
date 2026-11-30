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
  share regression checks. The manual checklist is in the README.
- Changes to the extension go through `extension/` (the Android bridge and the
  build-time patches in `extension/android-source-loader.cjs`), never through
  edits to the pinned `upstream/obsidian-clipper` submodule.

## Architecture

[`docs/architecture.md`](docs/architecture.md) explains the components and
the clip flow; [`docs/engineering-notes.md`](docs/engineering-notes.md)
records the root causes behind the less obvious decisions.

## Code of conduct

Be kind and assume good intent.
