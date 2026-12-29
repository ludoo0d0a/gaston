import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  bufferApproachPath,
  buildMapOverlayFeatures,
  corridorsForApproaches,
  ensureDangerCorridors,
} from "./dangerCorridor.js";
import { buildParisDemoFixture } from "./parisCorridorFixture.mjs";

describe("dangerCorridor (web)", () => {
  it("buffers a curved road path into a closed corridor ring", () => {
    // Gentle curve (not a straight chord) — several vertices.
    const path = [
      [2.347, 48.861],
      [2.3485, 48.8622],
      [2.3498, 48.8635],
      [2.3505, 48.8648],
      [2.351, 48.866],
    ];
    const ring = bufferApproachPath(path);
    assert.ok(ring.length >= 2 * (path.length - 1) + 1);
    assert.equal(ring[0][0], ring[ring.length - 1][0]);
    assert.equal(ring[0][1], ring[ring.length - 1][1]);
    // Corridor width ≈ 70 m: lon span at this lat should be clearly > 0.
    const lons = ring.map((p) => p[0]);
    assert.ok(Math.max(...lons) - Math.min(...lons) > 0.0003);
  });

  it("radar with curved approach → corridor feature, never a disc", () => {
    const path = [
      [2.36, 48.87],
      [2.361, 48.8705],
      [2.362, 48.8712],
      [2.3625, 48.872],
    ];
    const data = {
      radars: [
        {
          id: "r_curve",
          lat: 48.872,
          lon: 2.3625,
          danger_radius_m: 800,
          category: { id: "fixe", color: "#c62828" },
        },
      ],
      approaches: [
        {
          id: "ap_curve",
          radar_id: "r_curve",
          coordinates: path,
          distance_m: 350,
        },
      ],
      // Reproduce the GAS-25 / PR #449 fixture bug: approaches present, corridors absent.
      danger_corridors: [],
    };
    const { dangerFeatures, radarFeatures } = buildMapOverlayFeatures(data);
    assert.equal(radarFeatures.length, 1);
    assert.equal(dangerFeatures.length, 1);
    assert.equal(dangerFeatures[0].properties.kind, "corridor");
    assert.notEqual(dangerFeatures[0].properties.kind, "disc_fallback");
    const ring = dangerFeatures[0].geometry.coordinates[0];
    assert.ok(ring.length >= 4);
    // Not a near-circle: a disc of 64 steps would have ~65 vertices and near-constant radius.
    assert.ok(ring.length < 40, "corridor ring should not look like a dense disc");
  });

  it("radar without road path → pin only, no danger zone", () => {
    const data = {
      radars: [
        {
          id: "r_nopath",
          lat: 48.86,
          lon: 2.35,
          danger_radius_m: 500,
          category: { id: "feu_rouge", color: "#6a1b9a" },
        },
      ],
      approaches: [],
      danger_corridors: [],
    };
    const { dangerFeatures, radarFeatures, approachFeatures } =
      buildMapOverlayFeatures(data);
    assert.equal(radarFeatures.length, 1);
    assert.equal(dangerFeatures.length, 0);
    assert.equal(approachFeatures.length, 0);
  });

  it("skips empty / single-point approaches (no invented corridor)", () => {
    const corridors = corridorsForApproaches([
      { id: "a1", radar_id: "r1", coordinates: [] },
      { id: "a2", radar_id: "r1", coordinates: [[2.35, 48.86]] },
      { id: "a3", radar_id: "r1", coordinates: [[2.35, 48.86], [2.35, 48.86]] },
    ]);
    assert.equal(corridors.length, 0);
  });

  it("ensureDangerCorridors keeps valid API corridors and fills gaps", () => {
    const path = [
      [2.34, 48.85],
      [2.341, 48.851],
      [2.342, 48.852],
    ];
    const apiRing = bufferApproachPath(path);
    const ensured = ensureDangerCorridors({
      approaches: [
        { id: "ap1", radar_id: "r1", coordinates: path },
        {
          id: "ap2",
          radar_id: "r2",
          coordinates: [
            [2.35, 48.86],
            [2.351, 48.861],
            [2.352, 48.862],
          ],
        },
      ],
      danger_corridors: [
        {
          radar_id: "r1",
          approach_id: "ap1",
          coordinates: apiRing,
          half_width_m: 35,
        },
        // Malformed — must be replaced from approach.
        {
          radar_id: "r2",
          approach_id: "ap2",
          coordinates: [[2.35, 48.86]],
          half_width_m: 35,
        },
      ],
    });
    assert.equal(ensured.length, 2);
    assert.equal(ensured.find((c) => c.approach_id === "ap1").coordinates, apiRing);
    assert.ok(ensured.find((c) => c.approach_id === "ap2").coordinates.length >= 4);
  });

  it("Paris demo fixture: curved corridors + one pin-only radar", () => {
    const fixture = buildParisDemoFixture();
    assert.ok(fixture.radars.length >= 3);
    const noPath = fixture.radars.find((r) => r.id === "demo_nopath");
    assert.ok(noPath);
    assert.ok(
      !fixture.approaches.some((a) => a.radar_id === "demo_nopath"),
    );
    const { dangerFeatures, radarFeatures } = buildMapOverlayFeatures({
      ...fixture,
      // Force the client fill path (API omitted corridors).
      danger_corridors: [],
    });
    assert.equal(radarFeatures.length, fixture.radars.length);
    assert.equal(
      dangerFeatures.filter((f) => f.properties.kind === "corridor").length,
      fixture.approaches.length,
    );
    assert.ok(!dangerFeatures.some((f) => f.properties.kind === "disc_fallback"));
    assert.ok(
      !dangerFeatures.some((f) => f.properties.id === "demo_nopath"),
    );
    // Each corridor should follow a multi-vertex curve (not a 2-point ribbon only).
    for (const a of fixture.approaches) {
      assert.ok(a.coordinates.length >= 4, `${a.id} should be a curved path`);
    }
  });
});
