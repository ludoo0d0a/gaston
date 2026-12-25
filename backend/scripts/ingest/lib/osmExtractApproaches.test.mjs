import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  extractApproachesFromOsmXml,
  extractApproachesFromHighwayGeoJson,
  sampleOsmFixtureXml,
} from "./osmExtractApproaches.mjs";
import { bearingDeltaDeg } from "./geoMath.mjs";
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

  it("chains GeoJSON ways that only share an endpoint coordinate (Audun 51515)", () => {
    // North stub alone is bearing ~233° (wrong side). Shared endpoint must
    // pull the long south leg: travel ~27° (NE), far point south of the radar.
    const radar = { id: "fr_radar_51515", lat: 49.457781, lon: 5.961199, bidirectional: false };
    const geojson = JSON.stringify({
      type: "FeatureCollection",
      features: [
        {
          type: "Feature",
          properties: { id: "way/140099638", highway: "primary", ref: "D 16", name: "Route d'Aumetz" },
          geometry: {
            type: "LineString",
            coordinates: [
              [5.9629015, 49.4585828],
              [5.9617576, 49.4580331],
            ],
          },
        },
        {
          type: "Feature",
          properties: { id: "way/364577078", highway: "primary", ref: "D 16", name: "Route d'Aumetz" },
          geometry: {
            type: "LineString",
            coordinates: [
              [5.9617576, 49.4580331],
              [5.955, 49.45],
              [5.9502687, 49.4431674],
            ],
          },
        },
      ],
    });
    const approaches = extractApproachesFromHighwayGeoJson(geojson, [radar], {
      datasetVersion: "test",
    });
    assert.equal(approaches.length, 1);
    const a = approaches[0];
    assert.ok(bearingDeltaDeg(a.approach_bearing_deg, 27) < 40, `bearing ${a.approach_bearing_deg}`);
    assert.ok(bearingDeltaDeg(a.approach_bearing_deg, 233) > 90);
    assert.ok(a.coordinates[0][1] < radar.lat, "upstream end is south of the radar");
    assert.ok(a.distance_m > 500, `distance ${a.distance_m}`);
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
