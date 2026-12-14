import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { resources, translate } from "../build/desktop/src/ui/i18n/resources.js";

const read = (path) => readFileSync(path, "utf8");
const hash = (path) => createHash("sha256").update(readFileSync(path)).digest("hex");
test("Logo and Windows app icons are complete, with all ICO frames present", () => {
  const logo = "efd0954b42c77ef103995a03eeabd6db2ce2b28cc8648d36247b2f23c25bf0a2";
  assert.equal(hash("src/ui/logo.png"), logo);
  assert.equal(hash("dist/logo.png"), logo);
  assert.match(read("dist/app.js"), /logo\.png/);
  assert.match(read("dist/index.html"), /href="\.\/logo\.png"/);
  const config = JSON.parse(read("src-tauri/tauri.conf.json"));
  assert.equal(config.bundle.windows.nsis.installerIcon, "icons/icon.ico");
  assert.deepEqual(config.bundle.icon, ["icons/icon.ico", "icons/icon.png"]);
  assert.equal(
    hash("src-tauri/icons/icon.png"),
    "8a0f65d1aeea5c1ed41071bd36f26e8a5c9e9eb9772debabd98c08375fa97350",
  );
  assert.equal(
    hash("src-tauri/icons/icon.ico"),
    "73b1fc32c2612d63e14a6d6c0baf2878af39f47a685822e6e62170441454a405",
  );
  const ico = readFileSync("src-tauri/icons/icon.ico");
  assert.equal(ico.readUInt16LE(2), 1);
  assert.equal(ico.readUInt16LE(4), 7);
  for (let i = 6; i < 6 + 7 * 16; i += 16)
    assert.ok(ico.readUInt32LE(i + 12) + ico.readUInt32LE(i + 8) <= ico.length);
});
test("built UI loads its CSS, JavaScript and system fonts locally", () => {
  const html = read("dist/index.html"),
    css = read("dist/style.css");
  assert.match(html, /src="\.\/app.js"/);
  assert.match(html, /href="\.\/style.css"/);
  assert.doesNotMatch(html, /https?:|importmap|<script[^>]*>[^<]+/);
  assert.doesNotMatch(css, /@font-face|@import|url\(/i);
  assert.match(css, /font-family:\s*"Segoe UI",\s*system-ui,/);
  assert.match(css, /Microsoft YaHei UI/);
  const licenses = read("dist/THIRD-PARTY.txt");
  for (const dependency of ["react ", "react-dom ", "scheduler ", "@tauri-apps/api "])
    assert.ok(licenses.includes(dependency));
});
test("all desktop locales cover the same messages without staging features", () => {
  for (const [locale, dict] of Object.entries(resources)) {
    assert.deepEqual(Object.keys(dict).sort(), Object.keys(resources.en).sort());
    assert.equal(translate(locale, "brand.name"), "PlugWorldIM");
    assert.ok(!Object.keys(dict).some((key) => /^(?:plugin|ai|placeholder|web)\./.test(key)));
  }
});
