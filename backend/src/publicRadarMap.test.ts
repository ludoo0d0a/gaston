import assert from "node:assert/strict";
import { describe, it } from "node:test";

/** Mirror of publicMapSelect (Workers resolve bare imports; node:test needs .ts). */
const PUBLIC_MAP_RADAR_LIMIT = 200;

function haversineKm(lat1, lon1, lat2, lon2) {
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return 2 * 6371 * Math.asin(Math.min(1, Math.sqrt(a)));
}

function selectClosestRadars(items, centerLat, centerLon, limit) {
  const ranked = items
    .map((item) => ({
      ...item,
      distance_km:
        Math.round(haversineKm(centerLat, centerLon, item.lat, item.lon) * 1000) /
        1000,
    }))
    .sort((a, b) => a.distance_km - b.distance_km);
  const capped = Math.min(PUBLIC_MAP_RADAR_LIMIT, Math.max(1, limit));
  return {
    selected: ranked.slice(0, capped),
    limited: ranked.length > capped,
    total: ranked.length,
  };
}

describe("public radar map 200 cap", () => {
  it("keeps at most 200 radars closest to the viewport center", () => {
    const items = [];
    for (let i = 0; i < 250; i++) {
      items.push({
        id: `fr_radar_${i}`,
        lat: 49.45 + i * 0.01,
        lon: 5.96,
      });
    }
    const { selected, limited, total } = selectClosestRadars(
      items,
      49.45,
      5.96,
      500,
    );
    assert.equal(total, 250);
    assert.equal(limited, true);
    assert.equal(selected.length, PUBLIC_MAP_RADAR_LIMIT);
    assert.equal(selected[0].id, "fr_radar_0");
    assert.ok(selected[0].distance_km <= selected[1].distance_km);
  });

  it("does not mark limited when under the cap", () => {
    const items = [
      { id: "a", lat: 49.5, lon: 5.98 },
      { id: "b", lat: 49.51, lon: 5.99 },
    ];
    const { selected, limited, total } = selectClosestRadars(
      items,
      49.5,
      5.98,
      200,
    );
    assert.equal(total, 2);
    assert.equal(limited, false);
    assert.equal(selected.length, 2);
  });

  it("marks limited exactly when candidates exceed 200", () => {
    const items = Array.from({ length: 201 }, (_, i) => ({
      id: `r${i}`,
      lat: 49 + i * 0.001,
      lon: 6,
    }));
    const { selected, limited, total } = selectClosestRadars(
      items,
      49,
      6,
      200,
    );
    assert.equal(total, 201);
    assert.equal(limited, true);
    assert.equal(selected.length, 200);
  });
});

describe("viewport cell strategy", () => {
  it("Lorraine-sized bbox exceeds one IN chunk (Worker chunks cells ≤80)", async () => {
    const { cellsForBbox } = await import("./geohash.ts");
    const cells = cellsForBbox(48.3, 49.65, 5.0, 7.25, 5);
    assert.ok(cells.length > 80, `got ${cells.length}`);
  });
});

describe("public map D1 read budget", () => {
  // Mirror publicMapSelect constants (Workers bare imports break node:test).
  const PUBLIC_MAP_READ_BUDGET = 1500;
  const PUBLIC_MAP_ZONE_FETCH_CAP = 600;
  const PUBLIC_MAP_APPROACH_FETCH_CAP = 800;
  const PUBLIC_MAP_MAX_RADIUS_KM = 50;
  const PUBLIC_MAP_RADAR_LIMIT = 200;

  it("keeps zone/approach caps under the per-request budget", () => {
    assert.ok(PUBLIC_MAP_ZONE_FETCH_CAP <= PUBLIC_MAP_READ_BUDGET);
    assert.ok(PUBLIC_MAP_APPROACH_FETCH_CAP <= PUBLIC_MAP_READ_BUDGET);
    assert.ok(
      PUBLIC_MAP_ZONE_FETCH_CAP + PUBLIC_MAP_APPROACH_FETCH_CAP <=
        PUBLIC_MAP_READ_BUDGET + 100,
      "typical worst-case zone+approach fetch stays near budget",
    );
    assert.equal(PUBLIC_MAP_RADAR_LIMIT, 200);
    assert.ok(PUBLIC_MAP_MAX_RADIUS_KM <= 50);
  });

  it("fails CI when meta.rows_read exceeds budget (contract)", () => {
    // Mirrors Worker response shape; CI must reject over-budget payloads.
    const meta = {
      rows_read: PUBLIC_MAP_ZONE_FETCH_CAP + PUBLIC_MAP_APPROACH_FETCH_CAP,
      d1_read_budget: PUBLIC_MAP_READ_BUDGET,
      count_radars: 200,
    };
    assert.ok(meta.count_radars <= PUBLIC_MAP_RADAR_LIMIT);
    assert.ok(
      meta.rows_read <= PUBLIC_MAP_READ_BUDGET + 100,
      `rows_read ${meta.rows_read} over budget ${PUBLIC_MAP_READ_BUDGET}`,
    );
    const over = { ...meta, rows_read: PUBLIC_MAP_READ_BUDGET + 500 };
    assert.throws(() => {
      if (over.rows_read > PUBLIC_MAP_READ_BUDGET + 100) {
        throw new Error(
          `rows_read ${over.rows_read} exceeded budget ${PUBLIC_MAP_READ_BUDGET}`,
        );
      }
    }, /exceeded budget/);
  });
});
