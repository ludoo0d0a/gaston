import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  extractApproachesFromOsmXml,
  extractApproachesFromHighwayGeoJson,
  sampleOsmFixtureXml,
} from "./osmExtractApproaches.mjs";
import {
  extractApproachesFromOvertureRows,
  sampleOvertureRows,
} from "./overtureExtractApproaches.mjs";
import {
  bearingDeltaDeg,
  trimTowardRadar,
  polylineLengthM,
  minDistToPolylineM,
  nearestOnPolyline,
  splitApproachesAtRadar,
  haversineM,
} from "./geoMath.mjs";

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

  it("ignores footways and does not chain unnamed ways across a T-junction", () => {
    // Repro of LU Lux-ville osm_node_8536558559: nearest geometry was a footway
    // loop; without continuity rules the walk filled the whole block.
    const radar = {
      id: "osm_node_8536558559",
      lat: 49.61379,
      lon: 6.12054,
      bidirectional: true,
    };
    const geojson = JSON.stringify({
      type: "FeatureCollection",
      features: [
        {
          type: "Feature",
          properties: { id: "way/foot", highway: "footway", name: "Trottoir" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1205, 49.6137],
              [6.1206, 49.6138],
              [6.1207, 49.6139],
            ],
          },
        },
        {
          type: "Feature",
          properties: {
            id: "way/blvd-a",
            highway: "primary",
            name: "Boulevard Joseph II",
            maxspeed: "50",
          },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1195, 49.61379],
              [6.12054, 49.61379],
              [6.1215, 49.61379],
            ],
          },
        },
        {
          type: "Feature",
          properties: {
            id: "way/blvd-b",
            highway: "primary",
            name: "Boulevard Joseph II",
            maxspeed: "50",
          },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1215, 49.61379],
              [6.1225, 49.61379],
            ],
          },
        },
        {
          type: "Feature",
          properties: {
            id: "way/side",
            highway: "residential",
            name: "Allée Scheffer",
          },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.12054, 49.61379],
              [6.12054, 49.6145],
              [6.1215, 49.6145],
              [6.1215, 49.61379],
            ],
          },
        },
      ],
    });
    const approaches = extractApproachesFromHighwayGeoJson(geojson, [radar], {
      datasetVersion: "test",
    });
    assert.ok(approaches.length >= 1);
    for (const a of approaches) {
      assert.equal(a.road_class, "primary");
      assert.notEqual(a.road_class, "footway");
      assert.equal(a.name, "Boulevard Joseph II");
      assert.equal(a.maxspeed, 50);
      // Must not follow the residential loop (side street).
      for (const [lon, lat] of a.coordinates) {
        assert.ok(lat < 49.6142, `leaked off boulevard: ${lon},${lat}`);
      }
    }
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
              [5.9626874, 49.4584376],
              [5.9624621, 49.4583217],
              [5.9620813, 49.4581613],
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
              [5.9589015, 49.4569853],
              [5.9586386, 49.4568894],
              [5.9554274, 49.4555356],
              [5.9517212, 49.450507],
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

describe("geoMath point-to-segment snap", () => {
  // Sparse nodes ~400 m apart; radar sits ~10 m beside the mid-segment.
  const sparse = [
    [6.0, 48.0],
    [6.005, 48.0], // ~370 m east
  ];
  const midLon = 6.0025;
  const radarLat = 48.0 + 10 / 111320; // ~10 m north of the segment
  const radarLon = midLon;

  it("minDistToPolylineM uses segment projection, not nearest vertex", () => {
    const vertexMin = Math.min(
      haversineM(sparse[0][1], sparse[0][0], radarLat, radarLon),
      haversineM(sparse[1][1], sparse[1][0], radarLat, radarLon),
    );
    assert.ok(vertexMin > 120, `vertex-only would miss: ${vertexMin}`);
    const seg = minDistToPolylineM(sparse, radarLat, radarLon);
    assert.ok(seg < 20, `segment dist ${seg}`);
    assert.ok(seg < 120);
  });

  it("splitApproachesAtRadar snaps tip onto the segment (not a far vertex)", () => {
    const legs = splitApproachesAtRadar(sparse, radarLat, radarLon, 500);
    assert.equal(legs.length, 2);
    for (const leg of legs) {
      const tip = leg.coordinates[leg.coordinates.length - 1];
      const tipDist = haversineM(tip[1], tip[0], radarLat, radarLon);
      assert.ok(tipDist < 20, `tip snap ${tipDist}`);
    }
    const nearest = nearestOnPolyline(sparse, radarLat, radarLon);
    assert.ok(nearest.distM < 20);
    assert.ok(nearest.t > 0.2 && nearest.t < 0.8);
  });

  it("Mont-Blanc-style tunnel trunk within SNAP_M is accepted by distance", () => {
    // Radar ~98 m from a long tunnel trunk with sparse nodes (repro pattern).
    const tunnel = [
      [6.90, 45.862],
      [6.905, 45.864],
    ];
    const lat = 45.863;
    const lon = 6.9024;
    const d = minDistToPolylineM(tunnel, lat, lon);
    assert.ok(d < 120, `tunnel segment dist ${d}`);
  });
});
