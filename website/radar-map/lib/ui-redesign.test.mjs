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
    const popup = read("lib/radarPopup.js");
    assert.match(popup, /pop-m3/);
    assert.match(popup, /Détails →/);
    assert.match(js, /buildRadarPopupHtml/);
    assert.match(js, /radarDetailHref/);
    assert.doesNotMatch(js, /Champs source/);
    assert.doesNotMatch(js, /JSON\.stringify\(v\)/);
  });

  it("unknown speeds use shared formatSpeed helpers", () => {
    const mapJs = read("radar-map.js");
    const detailJs = read("radar.js");
    assert.match(mapJs, /formatSpeedCompact/);
    assert.match(mapJs, /buildRadarPopupHtml/);
    assert.match(detailJs, /formatSpeedKmH/);
    assert.doesNotMatch(mapJs, /vma \?\? props\.vma \?\? "\?"/);
  });

  it("popup has no Tout afficher button and no close cross", () => {
    const mapJs = read("radar-map.js");
    const css = read("radar-map.css");
    assert.match(mapJs, /closeButton:\s*false/);
    assert.match(mapJs, /shouldClearSelectionOnMapClick/);
    assert.match(mapJs, /Escape/);
    assert.doesNotMatch(mapJs, /Tout afficher/);
    assert.doesNotMatch(mapJs, /popClear/);
    assert.doesNotMatch(css, /pop-clear/);
  });



  it("corridors / approaches use radar category_color", () => {
    const js = read("radar-map.js");
    const corridors = read("lib/dangerCorridor.js");
    assert.match(js, /"fill-color": \["coalesce", \["get", "category_color"\]/);
    assert.match(js, /"line-color": \["coalesce", \["get", "category_color"\]/);
    assert.match(corridors, /category_color: color/);
  });

  it("never draws a disc_fallback danger zone", () => {
    const js = read("radar-map.js");
    assert.doesNotMatch(js, /disc_fallback/);
    assert.doesNotMatch(js, /circlePolygon/);
    assert.match(js, /buildMapOverlayFeatures/);
    const detail = read("radar.js");
    assert.doesNotMatch(detail, /disc_fallback/);
  });

  it("map uses smart upsert store (GAS-23)", () => {
    const js = read("radar-map.js");
    assert.match(js, /radarViewportStore/);
    assert.match(js, /upsertPayload/);
    assert.match(js, /shouldFetchViewport/);
    assert.match(js, /shouldClearSelectionAfterUpsert/);
    assert.match(js, /syncStoreCorridors/);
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
    // Long lists scroll inside the panel so nav links stay reachable.
    assert.match(css, /\.radar-list \{[\s\S]*?max-height:\s*min\(42vh, 18rem\)/);
    assert.match(css, /\.radar-list \{[\s\S]*?overflow-y:\s*auto/);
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
