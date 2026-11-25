import { createHash } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const projectDir = path.resolve(scriptDir, "..");
const sourceDir = path.join(
  projectDir,
  "upstream",
  "obsidian-clipper",
  "dist_firefox",
);
const targetDir = path.join(
  projectDir,
  "app",
  "src",
  "main",
  "assets",
  "extensions",
  "md-clip",
);

if (!fs.existsSync(path.join(sourceDir, "manifest.json"))) {
  throw new Error(`Firefox extension build is missing at ${sourceDir}`);
}

fs.rmSync(targetDir, { recursive: true, force: true });
fs.mkdirSync(path.dirname(targetDir), { recursive: true });
fs.cpSync(sourceDir, targetDir, { recursive: true });

const manifestPath = path.join(targetDir, "manifest.json");
const manifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
manifest.name = "Markdown Web Clipper";
manifest.description =
  "Unofficial Android web clipping prototype for saving pages to Obsidian.";
manifest.homepage_url = "https://github.com/obsidianmd/obsidian-clipper";
manifest.browser_specific_settings.gecko.id =
  "md-clip@huju.dev";
// The app's page tools talk to the background script over a native port.
manifest.permissions = [...new Set([...(manifest.permissions ?? []), "nativeMessaging", "geckoViewAddons"])];
delete manifest.icons;
if (manifest.action) {
  delete manifest.action.default_icon;
}
const upstreamVersion = manifest.version.split(".").slice(0, 3).join(".");
manifest.version = upstreamVersion;
fs.writeFileSync(manifestPath, `${JSON.stringify(manifest, null, 2)}\n`);

const textExtensions = new Set([".css", ".html", ".js", ".json", ".txt"]);
const visit = (directory) => {
  for (const entry of fs.readdirSync(directory, { withFileTypes: true })) {
    const filePath = path.join(directory, entry.name);
    if (entry.isDirectory()) {
      visit(filePath);
      continue;
    }
    if (!textExtensions.has(path.extname(entry.name))) {
      continue;
    }
    const original = fs.readFileSync(filePath, "utf8");
    const rebranded = original
      .replaceAll("Obsidian Web Clipper", "Markdown Web Clipper")
      .replaceAll(
        "The official extension for Obsidian.",
        "An unofficial Android clipping prototype.",
      );
    if (rebranded !== original) {
      fs.writeFileSync(filePath, rebranded);
    }
  }
};
visit(targetDir);

// The Obsidian logo is a trademark, which the MIT licence doesn't cover.
// Settings, highlights and the reader's "Add to Obsidian" button draw it as
// the same three SVG paths in a 0 0 256 256 viewBox; swap them for the app's
// paper clip (Material Icons "attach_file", Apache 2.0) scaled to that box.
const obsidianLogoPaths =
  /<path(?: class="purple")? d="M94\.82 149\.44[^"]*"\/><path(?: class="purple")? d="m82\.9 240\.79[^"]*"\/><path(?: class="purple")? d="M201\.87 197\.76[^"]*"\/>/g;
const paperClip =
  '<g transform="scale(10.6667) rotate(-22 12 12)"><path d="M16.5 6v11.5c0 2.21-1.79 4-4 4s-4-1.79-4-4V5c0-1.38 1.12-2.5 2.5-2.5s2.5 1.12 2.5 2.5v10.5c0 .55-.45 1-1 1s-1-.45-1-1V6H10v9.5c0 1.38 1.12 2.5 2.5 2.5s2.5-1.12 2.5-2.5V5c0-2.21-1.79-4-4-4S7 2.79 7 5v12.5c0 3.04 2.46 5.5 5.5 5.5s5.5-2.46 5.5-5.5V6h-1.5z"/></g>';
let replacedLogos = 0;
const logoLeftIn = [];
const replaceLogos = (directory) => {
  for (const entry of fs.readdirSync(directory, { withFileTypes: true })) {
    const filePath = path.join(directory, entry.name);
    if (entry.isDirectory()) {
      replaceLogos(filePath);
      continue;
    }
    if (!textExtensions.has(path.extname(entry.name))) {
      continue;
    }
    const original = fs.readFileSync(filePath, "utf8");
    const replaced = original.replace(obsidianLogoPaths, () => {
      replacedLogos += 1;
      return paperClip;
    });
    if (replaced !== original) {
      fs.writeFileSync(filePath, replaced);
    }
    if (replaced.includes("M94.82 149.44")) {
      logoLeftIn.push(path.relative(targetDir, filePath));
    }
  }
};
replaceLogos(targetDir);
// settings.html ×2, highlights.html ×2, the reader button ×1 (in each script
// that bundles reader.ts). Fail loudly if upstream moves or redraws it.
if (logoLeftIn.length > 0 || replacedLogos < 5) {
  throw new Error(
    `Obsidian logo replacement incomplete: replaced ${replacedLogos}, still in ${logoLeftIn.join(", ") || "none"}`,
  );
}
console.log(`Replaced ${replacedLogos} Obsidian logos with the paper clip`);

// The app's page tool row under the clipper has Reader and Highlight, so hide
// the clipper header's copies. The template picker, variables and settings stay.
// Also undo two phone-specific styles (see the comment in the style below).
const popupPath = path.join(targetDir, "popup.html");
const popupHtml = fs.readFileSync(popupPath, "utf8");
if (!popupHtml.includes('id="highlighter-mode"') || !popupHtml.includes('id="reader-mode"') || !popupHtml.includes("</head>")) {
  throw new Error("popup.html no longer has the highlighter and reader header buttons");
}
fs.writeFileSync(
  popupPath,
  popupHtml.replace(
    "</head>",
    "<style>" +
      "#highlighter-mode, #reader-mode { display: none !important; }" +
      // Firefox for Android gets a 20px base font and loses the ▾ menu next
      // to Add to Obsidian (Copy to clipboard, Save file) in favour of a
      // share button. Use the desktop-like size and bring the menu back.
      "html.is-firefox-mobile { font-size: 16px !important; }" +
      ".is-mobile .action-buttons #more-btn { display: flex !important; }" +
      ".is-mobile .action-buttons .share-btn { display: none !important; }" +
      // On phones the menu is a bottom sheet (position: fixed), but the
      // desktop #more-dropdown { bottom: 100% } wins and puts it above the
      // screen. Anchor it to the bottom.
      ".is-mobile #more-dropdown { bottom: 0 !important; margin-bottom: 0 !important; }" +
      // Phones round buttons to 2rem, but #more-btn's desktop corners win:
      // round its outer end like the rest of the Add to Obsidian pill.
      ".is-mobile .action-buttons #more-btn { border-start-end-radius: 2rem !important;" +
      " border-end-end-radius: 2rem !important; }" +
      // Its wrapper paints a grey square-cornered backing behind that end.
      ".is-mobile .action-buttons .menu-btn { background-color: transparent !important;" +
      " border-radius: 0 2rem 2rem 0 !important; }" +
      // The popup focuses Add to Obsidian on open, which draws a focus ring
      // around the pill on a touch screen. Keep the ring for keyboards only.
      ".is-mobile .action-buttons button:focus:not(:focus-visible) { box-shadow: none !important; }" +
      "</style>\n</head>",
  ),
);

// The settings page offers things that do nothing on Android or that the app
// handles itself: keyboard shortcuts, popup vs embedded (the app forces the
// popup), the store rating and upstream version rows, a Reader button with no
// page to read, and Export/Import all settings (the app's Sync does that).
const settingsPath = path.join(targetDir, "settings.html");
let settingsHtml = fs.readFileSync(settingsPath, "utf8");
for (const marker of [
  'id="hotkeys-subsection"',
  'id="open-behavior-dropdown"',
  'id="rate-extension"',
  'id="changelog-link"',
  'id="open-reader"',
  'id="export-all-settings-btn"',
  'id="import-all-settings-btn"',
  "</head>",
]) {
  if (!settingsHtml.includes(marker)) {
    throw new Error(`settings.html no longer contains ${marker}`);
  }
}
settingsHtml = settingsHtml.replace(
  "</head>",
  "<style>" +
    "#hotkeys-subsection, #rate-extension, #open-reader," +
    " .setting-item:has(#open-behavior-dropdown)," +
    " .setting-item:has(#changelog-link)," +
    " .setting-item:has(#export-all-settings-btn)," +
    " .setting-item:has(#import-all-settings-btn)" +
    " { display: none !important; }" +
    // The reader theme previews sit in a repeat(2, 1fr) grid on phones, and
    // a 1fr column can't shrink below its longest word. In the serif reading
    // font the bold titles ("Catppuccin") are wider than half the screen, so
    // the whole Reader section spilled off the right edge. Let them shrink;
    // the preview card already clips its content.
    " .reader-theme-option { min-width: 0; }" +
    "</style>\n</head>",
);
fs.writeFileSync(settingsPath, settingsHtml);

// The reader hides the highlighter bar (count, clear, undo/redo) because on
// desktop its toolbar has a highlight button. The app removes that button and
// highlights from its own tool row, so show the bar like on a normal page. On
// phones it sits at the bottom, clear of the reader toolbar at the top right.
const readerCssPath = path.join(targetDir, "reader.css");
const readerCss = fs.readFileSync(readerCssPath, "utf8");
const hiddenMenuRule = ".obsidian-reader-active .obsidian-highlighter-menu{display:none !important}";
if (!readerCss.includes(hiddenMenuRule)) {
  throw new Error("reader.css no longer hides the highlighter menu the expected way");
}
fs.writeFileSync(
  readerCssPath,
  readerCss.replace(hiddenMenuRule, ".obsidian-reader-active .obsidian-highlighter-menu{display:flex !important}"),
);

// Upstream calls showError('failedToToggleHighlighter') without defining the
// message, so the popup shows the raw key. Add an English fallback.
const englishMessagesPath = path.join(targetDir, "_locales", "en", "messages.json");
const englishMessages = JSON.parse(fs.readFileSync(englishMessagesPath, "utf8"));
englishMessages.failedToToggleHighlighter ??= {
  message: "Couldn't turn the highlighter on or off. Reload the page and try again.",
};
fs.writeFileSync(englishMessagesPath, `${JSON.stringify(englishMessages, null, "\t")}\n`);

fs.rmSync(path.join(targetDir, "icons"), { recursive: true, force: true });
fs.copyFileSync(
  path.join(projectDir, "upstream", "obsidian-clipper", "LICENSE"),
  path.join(targetDir, "UPSTREAM_LICENSE.txt"),
);

// GeckoView's ensureBuiltIn only reinstalls when the version changes. On the
// same version it keeps the old manifest and the background's recorded event
// listeners, so a code change alone may never run. A fourth version part
// hashed from every file of the extension makes any change reinstall it.
{
  const hash = createHash("sha256");
  const files = [];
  const collect = (dir) => {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const filePath = path.join(dir, entry.name);
      if (entry.isDirectory()) collect(filePath);
      else files.push(filePath);
    }
  };
  collect(targetDir);
  for (const filePath of files.sort()) {
    hash.update(path.relative(targetDir, filePath));
    hash.update(fs.readFileSync(filePath));
  }
  const stamp = (parseInt(hash.digest("hex").slice(0, 7), 16) % 999999999) + 1;
  const finalManifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
  finalManifest.version = `${upstreamVersion}.${stamp}`;
  fs.writeFileSync(manifestPath, `${JSON.stringify(finalManifest, null, 2)}\n`);
  console.log(`Extension version ${finalManifest.version}`);
}

console.log(`Prepared rebranded WebExtension at ${targetDir}`);
