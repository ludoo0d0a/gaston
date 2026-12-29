import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, it } from "node:test";
import {
  bufferApproachPath,
  buildMapOverlayFeatures,
  corridorsForApproaches,
  ensureDangerCorridors,
  extendsPastRadarTip,
  haversineM,
  hasSharpJoinSpike,
  HALF_WIDTH_M,
  maxCentrelineDriftM,
} from "./dangerCorridor.js";
import { buildParisDemoFixture } from "./parisCorridorFixture.mjs";

const HERE = dirname(fileURLToPath(import.meta.url));
const OSM = JSON.parse(
  readFileSync(join(HERE, "parisOsmWays.json"), "utf8"),
);

describe("dangerCorridor (web)", () => {
  it("buffers a curved road path into a closed corridor ring", () => {
    const path = [
      [2.347, 48.861],
      [2.3485, 48.8622],
      [2.3498, 48.8635],
      [2.3505, 48.8648],
      [2.351, 48.866],
    ];
    const ring = bufferApproachPath(path);
    assert.ok(ring.length >= 2 * path.length);
    assert.equal(ring[0][0], ring[ring.length - 1][0]);
    assert.equal(ring[0][1], ring[ring.length - 1][1]);
  });

  it("radar with curved approach → corridor feature, never a disc", () => {
    const path = OSM.ways["20859602"].coordinates;
    const tip = path[path.length - 1];
    const data = {
      radars: [
        {
          id: "r_curve",
          lat: tip[1],
          lon: tip[0],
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
      danger_corridors: [],
    };
    const { dangerFeatures, radarFeatures } = buildMapOverlayFeatures(data);
    assert.equal(radarFeatures.length, 1);
    assert.equal(dangerFeatures.length, 1);
    assert.equal(dangerFeatures[0].properties.kind, "corridor");
    assert.notEqual(dangerFeatures[0].properties.kind, "disc_fallback");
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

  it("Paris OSM fixture: real way IDs, bend + oneway + pin-only", () => {
    const fixture = buildParisDemoFixture();
    assert.deepEqual(fixture.meta.osm_ways.sort(), [20859602, 22715945, 284302748].sort());
    const renard = fixture.approaches.find((a) => a.osm_way_id === 20859602);
    assert.ok(renard);
    assert.equal(renard.oneway, true);
    assert.ok(OSM.ways["20859602"].max_turn_deg >= 30, "Renard must be a clear bend");
    assert.ok(fixture.approaches.every((a) => a.oneway === true));
    assert.ok(fixture.radars.some((r) => r.id === "demo_nopath"));
    assert.ok(!fixture.approaches.some((a) => a.radar_id === "demo_nopath"));

    const { dangerFeatures, radarFeatures } = buildMapOverlayFeatures({
      ...fixture,
      danger_corridors: [],
    });
    assert.equal(radarFeatures.length, fixture.radars.length);
    assert.equal(dangerFeatures.length, fixture.approaches.length);
    assert.ok(!dangerFeatures.some((f) => f.properties.kind === "disc_fallback"));
    assert.ok(!dangerFeatures.some((f) => f.properties.id === "demo_nopath"));
  });

  it("corridor centre line stays on the source OSM way", () => {
    for (const way of Object.values(OSM.ways)) {
      const drift = maxCentrelineDriftM(way.coordinates);
      assert.ok(
        drift < HALF_WIDTH_M * 0.35,
        `way/${way.osm_way_id} centreline drift ${drift.toFixed(1)} m`,
      );
    }
    const fixture = buildParisDemoFixture();
    for (const a of fixture.approaches) {
      const drift = maxCentrelineDriftM(a.coordinates);
      assert.ok(drift < HALF_WIDTH_M * 0.35, `${a.id} drift ${drift}`);
    }
  });

  it("one-way approach corridor does not extend past the radar tip", () => {
    const fixture = buildParisDemoFixture();
    for (const a of fixture.approaches) {
      assert.equal(a.oneway, true);
      const tip = a.coordinates[a.coordinates.length - 1];
      const radar = fixture.radars.find((r) => r.id === a.radar_id);
      assert.ok(haversineM(tip[0], tip[1], radar.lon, radar.lat) < 1);
      assert.equal(
        extendsPastRadarTip(a.coordinates),
        false,
        `${a.id} must not extend past tip`,
      );
    }
  });

  it("sharp bends do not produce join spikes (miter limited)", () => {
    // Synthetic ~90° bend — old per-segment buffer spiked; miter must not.
    const rightAngle = [
      [2.35, 48.86],
      [2.351, 48.86],
      [2.351, 48.861],
    ];
    assert.equal(hasSharpJoinSpike(rightAngle), false);
    const drift = maxCentrelineDriftM(rightAngle);
    assert.ok(drift < HALF_WIDTH_M * 0.5, `right-angle drift ${drift}`);

    const renard = OSM.ways["20859602"].coordinates;
    assert.equal(hasSharpJoinSpike(renard), false);
    assert.ok(maxCentrelineDriftM(renard) < HALF_WIDTH_M * 0.35);
  });
});
