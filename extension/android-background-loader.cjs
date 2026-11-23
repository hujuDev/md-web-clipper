// Webpack loader for upstream src/background.ts.
//
// Firefox for Android (GeckoView) has no `browser.commands` (keyboard
// shortcuts) and no `browser.contextMenus`. Upstream registers listeners on
// both at the top level, so the background script throws halfway through
// start-up: everything declared after the throw (the highlighter's context
// menu helper, the action and storage listeners, `initialize()`) never runs.
// Toggling the highlighter then fails with "failedToToggleHighlighter".
//
// Each patch must match exactly once so an upstream update fails the build
// instead of silently dropping a fix.
const patches = [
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

module.exports = function androidBackgroundLoader(source) {
  let patched = source;
  for (const [from, to] of patches) {
    const count = patched.split(from).length - 1;
    if (count !== 1) {
      throw new Error(
        `android-background-loader: expected 1 match for ${JSON.stringify(from)}, found ${count}`,
      );
    }
    patched = patched.replace(from, to);
  }
  return patched;
};
