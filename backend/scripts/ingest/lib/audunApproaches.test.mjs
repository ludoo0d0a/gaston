/**
 * Real-data fixture tests: Audun-le-Tiche (57390) radars from data.gouv + OSM roads.
 *
 * - fr_radar_51515 @ 49.457781, 5.961199 — entrée ville, VMA 70, D16 Route d'Aumetz
 * - fr_radar_51514 @ 49.44235, 5.949428 — entre Audun et A30, D16 en courbe, double sens
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, it } from "node:test";
import { extractApproachesFromOsmXml } from "./osmExtractApproaches.mjs";
import {
  pathChordRatio,
  maxTurnDeg,
  bearingDeltaDeg,
  haversineM,
} from "./geoMath.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const FIXTURE = join(__dirname, "../fixtures/audun-le-tiche");
const xml = readFileSync(join(FIXTURE, "roads.osm"), "utf8");
const meta = JSON.parse(readFileSync(join(FIXTURE, "radars.json"), "utf8"));

function radarMeta(role) {
  return meta.radars.find((r) => r.role === role);
}

describe("Audun-le-Tiche real fixtures", () => {
  it("identifies entrance 51515 and A30-curve 51514 from meta", () => {
    const entrance = radarMeta("entrance");
    const curve = radarMeta("a30_curve_bidi");
    assert.equal(entrance.id, "fr_radar_51515");
    assert.equal(entrance.vma, 70);
    assert.equal(entrance.lat, 49.457781);
    assert.equal(entrance.lon, 5.961199);
    assert.equal(curve.id, "fr_radar_51514");
    assert.equal(curve.vma, 70);
    assert.equal(curve.lat, 49.44235);
    assert.equal(curve.lon, 5.949428);
    assert.equal(curve.bidirectional, true);
  });

  it("entrance radar 51515: approach follows D16 toward radar with expected length", () => {
    const r = radarMeta("entrance");
    const approaches = extractApproachesFromOsmXml(
      xml,
      [{ id: r.id, lat: r.lat, lon: r.lon, bidirectional: r.bidirectional }],
      { datasetVersion: "fixture-audun" },
    );
    assert.ok(approaches.length >= r.expected_min_approaches);
    const a = approaches[0];
    assert.equal(a.radar_id, "fr_radar_51515");
    assert.ok((a.ref || "").replace(/\s/g, "").includes("D16"));
    assert.ok(
      a.distance_m >= r.expected_min_distance_m &&
        a.distance_m <= r.expected_max_distance_m,
      `distance ${a.distance_m}`,
    );
    // Geometry ordered toward radar: tip closer than far end
    const tip = a.coordinates[a.coordinates.length - 1];
    const far = a.coordinates[0];
    const tipDist = haversineM(tip[1], tip[0], r.lat, r.lon);
    const farDist = haversineM(far[1], far[0], r.lat, r.lon);
    assert.ok(tipDist < farDist, `tip ${tipDist} far ${farDist}`);
    assert.ok(tipDist < 120, `snap distance ${tipDist}`);
    // Not a straight chord (road has mild curvature)
    assert.ok(pathChordRatio(a.coordinates) > 1.005);
    assert.ok(a.coordinates.length >= 4);
    assert.ok(maxTurnDeg(a.coordinates) < 45, "no U-turn artifacts");
    // Entrée de ville: traffic comes from the south (Aumetz), radar on the right.
    assert.ok(
      bearingDeltaDeg(a.approach_bearing_deg, 40) < 50,
      `expected south approach, got bearing ${a.approach_bearing_deg}`,
    );
    assert.ok(
      a.coordinates[0][1] < r.lat,
      `upstream end should be south of the radar, lat=${a.coordinates[0][1]}`,
    );
  });

  it("A30-curve radar 51514: manual override forces bidirectional when source is uni", async () => {
    const { applyRadarOverrides } = await import("./radarOverrides.mjs");
    const r = radarMeta("a30_curve_bidi");
    const [radar] = applyRadarOverrides(
      [{ id: r.id, lat: r.lat, lon: r.lon, bidirectional: false, props: {} }],
      [
        {
          radar_id: r.id,
          bidirectional: 1,
          disabled: 0,
          author: "ludovic.valente@gmail.com",
          note: "D16 courbe",
          updated_at: "2026-12-26T02:45:00.000Z",
        },
      ],
    );
    assert.equal(radar.bidirectional, true);
    const approaches = extractApproachesFromOsmXml(xml, [radar], {
      datasetVersion: "fixture-audun",
    });
    assert.equal(approaches.length, 2);
  });

  it("A30-curve radar 51514: two opposite approaches following the curve", () => {
    const r = radarMeta("a30_curve_bidi");
    const approaches = extractApproachesFromOsmXml(
      xml,
      [{ id: r.id, lat: r.lat, lon: r.lon, bidirectional: true }],
      { datasetVersion: "fixture-audun" },
    );
    assert.equal(approaches.length, r.expected_approaches);

    for (const a of approaches) {
      assert.equal(a.radar_id, "fr_radar_51514");
      assert.ok((a.ref || "").replace(/\s/g, "").includes("D16"));
      assert.ok(
        a.distance_m >= r.expected_min_distance_m &&
          a.distance_m <= r.expected_max_distance_m,
        `distance ${a.distance_m}`,
      );
      assert.ok(a.coordinates.length >= r.expected_min_vertices);
      const tip = a.coordinates[a.coordinates.length - 1];
      const far = a.coordinates[0];
      const tipDist = haversineM(tip[1], tip[0], r.lat, r.lon);
      const farDist = haversineM(far[1], far[0], r.lat, r.lon);
      assert.ok(tipDist < farDist);
      assert.ok(tipDist < 120);
      // Follows actual road curve — not a 2-point straight ribbon
      assert.ok(
        pathChordRatio(a.coordinates) >= r.expected_min_path_chord_ratio,
        `ratio ${pathChordRatio(a.coordinates)}`,
      );
      assert.ok(maxTurnDeg(a.coordinates) < 45);
      assert.ok(a.approach_bearing_deg != null);
    }

    const delta = bearingDeltaDeg(
      approaches[0].approach_bearing_deg,
      approaches[1].approach_bearing_deg,
    );
    assert.ok(
      delta >= r.expected_bearing_delta_min_deg,
      `opposite bearings delta=${delta}`,
    );
  });
});
