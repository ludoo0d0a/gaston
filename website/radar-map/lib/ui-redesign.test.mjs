import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, "..");

function read(name) {
  return readFileSync(join(ROOT, name), "utf8");
}

describe("radar web UI redesign", () => {
  it("map popup is compact M3 first-level (no raw props dump)", () => {
    const js = read("radar-map.js");
    assert.match(js, /pop-m3/);
    assert.match(js, /Détails →/);
    assert.match(js, /radarDetailHref/);
    assert.doesNotMatch(js, /Champs source/);
    assert.doesNotMatch(js, /JSON\.stringify\(v\)/);
  });

  it("corridors / approaches use radar category_color", () => {
    const js = read("radar-map.js");
    assert.match(js, /"fill-color": \["coalesce", \["get", "category_color"\]/);
    assert.match(js, /"line-color": \["coalesce", \["get", "category_color"\]/);
    assert.match(js, /category_color: color/);
  });

  it("theme toggle lives in the side nav, not the top trailing slot", () => {
    const nav = read("lib/appNav.js");
    assert.match(nav, /drawerTopHtml/);
    assert.match(nav, /app-nav-drawer-footer/);
    assert.match(nav, /themeToggleHtml\("drawer"\)/);
    assert.match(nav, /themeToggleHtml\("rail"\)/);
    assert.match(nav, /export function closeAppNav/);
    assert.doesNotMatch(
      nav,
      /const trailing = `\$\{themeToggleHtml\(\)\}/,
    );
  });

  it("mobile Radars panel mounts in the drawer; no bottom sheet drag", () => {
    const js = read("radar-map.js");
    const html = read("index.html");
    const css = read("radar-map.css");
    assert.match(js, /nav-map-panel/);
    assert.match(js, /drawerTopHtml/);
    assert.match(js, /LIST_NODES/);
    assert.match(js, /closeAppNav/);
    assert.match(js, /LEGEND_NODES/);
    assert.doesNotMatch(js, /setSheetState|initSheetDrag|sheetHandle/);
    assert.doesNotMatch(html, /sheet-handle|data-state="peek"/);
    assert.match(css, /\.radar-sheet \{\s*[\s\S]*?display:\s*none/);
    assert.match(css, /@media \(min-width: 900px\)[\s\S]*?\.radar-sheet \{[\s\S]*?display:\s*flex/);
  });

  it("auto-centers on GPS when no deep-link", () => {
    const js = read("radar-map.js");
    assert.match(js, /maybeCenterOnGps/);
    assert.match(js, /navigator\.geolocation\.getCurrentPosition/);
    assert.match(js, /userMovedMap/);
  });

  it("dedicated radar detail page exists", () => {
    const html = read("radar.html");
    const js = read("radar.js");
    assert.match(html, /gaston-theme/);
    assert.match(html, /radar-detail-page/);
    assert.match(js, /mountAppNav/);
    assert.match(js, /Voir sur la carte/);
    assert.match(js, /radar-edit\.html/);
  });
});
