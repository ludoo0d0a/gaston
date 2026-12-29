import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  buildRadarPopupHtml,
  shouldClearSelectionAfterUpsert,
  shouldClearSelectionOnMapClick,
  shouldRestoreOverlaysOnPopupClose,
} from "./radarPopup.js";

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

describe("radar popup close / restore", () => {
  it("clears on empty-map tap, not on radar tap", () => {
    assert.equal(
      shouldClearSelectionOnMapClick({
        radarHitCount: 0,
        gestureWasPanOrZoom: false,
      }),
      true,
    );
    assert.equal(
      shouldClearSelectionOnMapClick({
        radarHitCount: 1,
        gestureWasPanOrZoom: false,
      }),
      false,
    );
  });

  it("does not clear after drag or zoom gestures", () => {
    assert.equal(
      shouldClearSelectionOnMapClick({
        radarHitCount: 0,
        gestureWasPanOrZoom: true,
      }),
      false,
    );
  });

  it("restores overlays when popup closes with a selection", () => {
    assert.equal(shouldRestoreOverlaysOnPopupClose("radar-1"), true);
    assert.equal(shouldRestoreOverlaysOnPopupClose(null), false);
    assert.equal(shouldRestoreOverlaysOnPopupClose(""), false);
  });

  it("clears selection after upsert when selected radar left the snapshot", () => {
    assert.equal(
      shouldClearSelectionAfterUpsert("keep", [{ id: "keep" }, { id: "other" }]),
      false,
    );
    assert.equal(
      shouldClearSelectionAfterUpsert("gone", [{ id: "keep" }]),
      true,
    );
    assert.equal(shouldClearSelectionAfterUpsert(null, [{ id: "keep" }]), false);
    assert.equal(shouldClearSelectionAfterUpsert("gone", []), true);
  });
});

describe("buildRadarPopupHtml", () => {
  it("shows - km/h for unknown speed and only Détails CTA", () => {
    const html = buildRadarPopupHtml({
      typeLabel: "Radar feu rouge",
      color: "#c62828",
      vma: "NA",
      address: "62 Avenue Aristide Briand 92120 Montrouge",
      approachText: "1 approche · 67 m",
      detailHref: "/radar.html?id=1",
      escapeHtml,
    });
    assert.match(html, /- km\/h/);
    assert.match(html, /Détails →/);
    assert.doesNotMatch(html, /Tout afficher/);
    assert.doesNotMatch(html, /pop-clear/);
    assert.doesNotMatch(html, /popClear/);
    assert.doesNotMatch(html, /\bNA\b/);
  });

  it("keeps known speeds and switches content without a clear button", () => {
    const html = buildRadarPopupHtml({
      typeLabel: "Radar fixe",
      color: "#1565c0",
      vma: 90,
      address: "",
      approachText: "2 approches",
      detailHref: "/radar.html?id=2",
      escapeHtml,
    });
    assert.match(html, /90 km\/h/);
    assert.match(html, /Adresse non renseignée/);
    assert.doesNotMatch(html, /Tout afficher/);
  });
});
