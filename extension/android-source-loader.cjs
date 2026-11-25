// Webpack loader that patches upstream sources for the Android wrapper.
//
// src/background.ts:
// Firefox for Android (GeckoView) has no `browser.commands` (keyboard
// shortcuts) and no `browser.contextMenus`. Upstream registers listeners on
// both at the top level, so the background script throws halfway through
// start-up: everything declared after the throw (the highlighter's context
// menu helper, the action and storage listeners, `initialize()`) never runs.
// Toggling the highlighter then fails with "failedToToggleHighlighter".
//
// src/core/popup.ts: the highlighter and reader buttons return to the page.
// Upstream closes the popup only when highlighting turns on; in the app the
// popup covers the page, so both buttons go back to it every time.
//
// Each patch must match exactly once so an upstream update fails the build
// instead of silently dropping a fix.
const backgroundPatches = [
  [
    "browser.commands.onCommand.addListener(",
    "browser.commands?.onCommand.addListener(",
  ],
  [
    "browser.contextMenus.onClicked.addListener(",
    "browser.contextMenus?.onClicked.addListener(",
  ],
  [
    "\t\tawait browser.contextMenus.removeAll();",
    "\t\tif (!browser.contextMenus) return;\n\t\tawait browser.contextMenus.removeAll();",
  ],
  // The app opens the clipper through the toolbar action's popup. An
  // "embedded" or "reader" open behaviour imported from desktop settings
  // would clear that popup, so the wrapper always keeps it.
  [
    "\tcurrentOpenBehavior = openBehavior;",
    "\topenBehavior = 'popup';\n\tcurrentOpenBehavior = openBehavior;",
  ],
];

// Gecko ignores window.close() in the popup ("Scripts may only close windows
// that were opened by a script"), so these buttons load a link the app
// intercepts (MainActivity.SHOW_PAGE_URI) to switch back to the page.
const SHOW_PAGE = "window.location.href = 'webclipper:show-page'";
const popupPatches = [
  [
    "\t\t\tif (isNowActive && !isSidePanel && !isIframe) {\n\t\t\t\tsetTimeout(() => window.close(), 50);",
    `\t\t\tif (!isSidePanel && !isIframe) {\n\t\t\t\tsetTimeout(() => { ${SHOW_PAGE}; }, 50);`,
  ],
  [
    "\t\tif (!isSidePanel && !isIframe) {\n\t\t\twindow.close();\n\t\t}\n\t} catch (error) {\n\t\tconsole.error('Error toggling reader mode:'",
    `\t\tif (!isSidePanel && !isIframe) {\n\t\t\t${SHOW_PAGE};\n\t\t}\n\t} catch (error) {\n\t\tconsole.error('Error toggling reader mode:'`,
  ],
];

// src/utils/hotkeys.ts: the settings page lists keyboard shortcuts through
// browser.commands, which Android lacks; list none instead of throwing.
const hotkeysPatches = [
  [
    "const commands = await browser.commands.getAll();",
    "const commands = browser.commands ? await browser.commands.getAll() : [];",
  ],
];

// src/utils/reader.ts: the reader toolbar's "Add to Obsidian" button opens
// the clipper inside the page; the app's Clip button already does that, so
// leave it out of the toolbar.
const readerPatches = [
  [
    "\t\ttriggerGroup.appendChild(addToObsidianBtn);\n",
    "",
  ],
  // The app's page tool row has Highlight; don't show it twice.
  [
    "\t\ttriggerGroup.appendChild(highlighterBtn);\n",
    "",
  ],
  // The clip view's Add to Obsidian ▾ menu has the same save options.
  [
    "\t\ttriggerGroup.appendChild(clipButton);\n",
    "",
  ],
  // Entering the reader strips the body's attributes, including the
  // obsidian-highlighter-active class it later checks to re-activate the
  // highlighter. So with highlighting on, the bar (count, clear, undo) never
  // came back. Remember the state before the body is cleared.
  [
    "\t\t\t// Clear body attributes\n",
    "\t\t\tconst wasHighlighterActive = doc.body.classList.contains('obsidian-highlighter-active');\n" +
      "\t\t\t// Clear body attributes\n",
  ],
  [
    "\t\t\tif (doc.body.classList.contains('obsidian-highlighter-active')) {\n\t\t\t\thl().toggleHighlighterMenu(true);\n",
    "\t\t\tif (wasHighlighterActive) {\n\t\t\t\thl().toggleHighlighterMenu(true);\n",
  ],
];

// src/utils/highlighter.ts: loading the saved highlights doesn't refresh the
// highlighter bar. When the app turns highlighting back on right after a
// reload (leaving the reader), the bar is drawn before they load and shows 0.
const highlighterPatches = [
  [
    "\t\tbumpHighlightsVersion();\n\t}\n\tlastAppliedVersion = highlightsVersion;\n}\n",
    "\t\tbumpHighlightsVersion();\n\t}\n\tlastAppliedVersion = highlightsVersion;\n" +
      "\tif (document.body.classList.contains('obsidian-highlighter-active')) updateHighlighterMenu();\n}\n",
  ],
];

const fs = require("fs");
const path = require("path");
// Appended to src/background.ts: the native port the app's page tools use.
const androidBridge = fs.readFileSync(
  path.join(__dirname, "android-bridge.ts"),
  "utf8",
);

module.exports = function androidSourceLoader(source) {
  const file = this.resourcePath.replaceAll("\\", "/");
  const patches = file.endsWith("/src/background.ts")
    ? backgroundPatches
    : file.endsWith("/src/core/popup.ts")
      ? popupPatches
      : file.endsWith("/src/utils/hotkeys.ts")
        ? hotkeysPatches
        : file.endsWith("/src/utils/reader.ts")
          ? readerPatches
          : file.endsWith("/src/utils/highlighter.ts")
            ? highlighterPatches
            : [];
  let patched = source;
  for (const [from, to] of patches) {
    const count = patched.split(from).length - 1;
    if (count !== 1) {
      throw new Error(
        `android-source-loader: expected 1 match for ${JSON.stringify(from)}, found ${count}`,
      );
    }
    patched = patched.replace(from, to);
  }
  if (file.endsWith("/src/background.ts")) {
    patched += androidBridge;
  }
  return patched;
};
