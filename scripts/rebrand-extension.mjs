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
  "gecko-clipper",
);

if (!fs.existsSync(path.join(sourceDir, "manifest.json"))) {
  throw new Error(`Firefox extension build is missing at ${sourceDir}`);
}

fs.rmSync(targetDir, { recursive: true, force: true });
fs.mkdirSync(path.dirname(targetDir), { recursive: true });
fs.cpSync(sourceDir, targetDir, { recursive: true });

const manifestPath = path.join(targetDir, "manifest.json");
const manifest = JSON.parse(fs.readFileSync(manifestPath, "utf8"));
manifest.name = "Gecko Clipper MVP";
manifest.description =
  "Unofficial Android web clipping prototype for saving pages to Obsidian.";
manifest.homepage_url = "https://github.com/obsidianmd/obsidian-clipper";
manifest.browser_specific_settings.gecko.id =
  "gecko-clipper-mvp@huju.local";
delete manifest.icons;
if (manifest.action) {
  delete manifest.action.default_icon;
}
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
      .replaceAll("Obsidian Web Clipper", "Gecko Clipper MVP")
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

fs.rmSync(path.join(targetDir, "icons"), { recursive: true, force: true });
fs.copyFileSync(
  path.join(projectDir, "upstream", "obsidian-clipper", "LICENSE"),
  path.join(targetDir, "UPSTREAM_LICENSE.txt"),
);

console.log(`Prepared rebranded WebExtension at ${targetDir}`);
