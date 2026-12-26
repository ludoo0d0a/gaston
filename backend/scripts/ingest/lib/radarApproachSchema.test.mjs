import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  ATTRIBUTION,
  approachId,
  buildApproach,
  normalizeRoadClass,
  defaultUpstreamMeters,
  approachToSqlRow,
} from "./radarApproachSchema.mjs";
import { encodeGeohash, cellsForBbox } from "./geohash.mjs";

describe("radarApproachSchema", () => {
  it("normalizes OSM and Overture classes", () => {
    assert.equal(normalizeRoadClass("motorway"), "motorway");
    assert.equal(normalizeRoadClass("freeway"), "motorway");
    assert.equal(normalizeRoadClass("major"), "primary");
  });

  it("builds a stable approach with geohash cell", () => {
    const a = buildApproach({
      provider: "osm",
      radar_id: "fr_radar_1",
      provider_feature_id: "way/123",
      road_class: "primary",
      coordinates: [
        [6.1, 48.7],
        [6.11, 48.701],
      ],
      radar_lat: 48.702,
      radar_lon: 6.12,
      distance_m: 1200,
      dataset_version: "2026-03-01",
    });
    assert.equal(a.id, approachId({
      provider: "osm",
      radarId: "fr_radar_1",
      featureId: "way/123",
    }));
    assert.equal(a.attribution, ATTRIBUTION.osm);
    const row = approachToSqlRow(a);
    assert.equal(row.cell, encodeGeohash(48.702, 6.12, 5));
    assert.ok(row.geom_json.includes("6.1"));
  });

  it("rejects short geometries", () => {
    assert.throws(() =>
      buildApproach({
        provider: "osm",
        radar_id: "x",
        provider_feature_id: "w",
        coordinates: [[1, 2]],
        radar_lat: 1,
        radar_lon: 2,
      }),
    );
  });

  it("default upstream lengths scale with class", () => {
    assert.equal(defaultUpstreamMeters("motorway"), 4000);
    assert.equal(defaultUpstreamMeters("residential"), 500);
  });
});

describe("geohash", () => {
  it("encodes known precision-5 cell", () => {
    const h = encodeGeohash(48.693, 6.183, 5);
    assert.equal(h.length, 5);
    assert.match(h, /^[0-9bcdefghjkmnpqrstuvwxyz]+$/);
  });

  it("cellsForBbox returns neighbors covering the box", () => {
    const cells = cellsForBbox(48.69, 48.71, 6.17, 6.19, 5);
    assert.ok(cells.length >= 1);
    assert.ok(cells.includes(encodeGeohash(48.70, 6.18, 5)));
  });
});
