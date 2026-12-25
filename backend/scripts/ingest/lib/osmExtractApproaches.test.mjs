import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  extractApproachesFromOsmXml,
  sampleOsmFixtureXml,
} from "./osmExtractApproaches.mjs";
import {
  extractApproachesFromOvertureRows,
  sampleOvertureRows,
} from "./overtureExtractApproaches.mjs";
import { trimTowardRadar, polylineLengthM } from "./geoMath.mjs";

describe("OSM extract", () => {
  it("matches fixture way to nearby radar", () => {
    const radars = [{ id: "fr_radar_fixture", lat: 48.694, lon: 6.184 }];
    const approaches = extractApproachesFromOsmXml(sampleOsmFixtureXml(), radars, {
      datasetVersion: "test",
    });
    assert.ok(approaches.length >= 1);
    const a = approaches[0];
    assert.equal(a.provider, "osm");
    assert.equal(a.road_class, "primary");
    assert.equal(a.name, "Avenue Foch");
    assert.ok(a.coordinates.length >= 2);
    assert.equal(a.attribution.includes("OpenStreetMap"), true);
  });
});

describe("Overture extract", () => {
  it("maps sample rows to approaches", () => {
    const radars = [{ id: "fr_radar_fixture", lat: 48.694, lon: 6.184 }];
    const approaches = extractApproachesFromOvertureRows(sampleOvertureRows(), radars, {
      datasetVersion: "2026-12-16.0",
    });
    assert.ok(approaches.length >= 1);
    assert.equal(approaches[0].provider, "overture");
    assert.equal(approaches[0].maxspeed, 50);
    // Non-oneway sample → two inbound legs (or at least one toward radar)
    for (const a of approaches) {
      assert.equal(a.direction, "toward_radar");
      assert.ok(a.coordinates.length >= 2);
    }
  });
});

describe("geoMath trimTowardRadar", () => {
  it("orders last vertex near radar", () => {
    const coords = [
      [6.18, 48.692],
      [6.182, 48.693],
      [6.184, 48.694],
      [6.186, 48.695],
    ];
    const trimmed = trimTowardRadar(coords, 48.694, 6.184, 2000);
    assert.ok(trimmed.length >= 2);
    const last = trimmed[trimmed.length - 1];
    const first = trimmed[0];
    // Tip should be closer to radar than the far end.
    const tipDist = Math.hypot(last[1] - 48.694, last[0] - 6.184);
    const farDist = Math.hypot(first[1] - 48.694, first[0] - 6.184);
    assert.ok(tipDist <= farDist);
    assert.ok(polylineLengthM(trimmed) > 0);
  });
});
