import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  buildFixtureRadars,
  selectFixturePayload,
  simulatePanZoomStability,
} from "./fixtureRadarApi.mjs";
import {
  beginRequest,
  createRadarViewportStore,
  missingStableIds,
  padBounds,
  storeSnapshot,
  upsertPayload,
} from "./radarViewportStore.js";

describe("fixture radar API sampling", () => {
  it("caps at 200 closest and reports limited", () => {
    const all = buildFixtureRadars({ count: 420 });
    const page = selectFixturePayload(all, {
      lat: 49.3,
      lon: 5.9,
      min_lat: 48.9,
      max_lat: 49.7,
      min_lon: 5.4,
      max_lon: 6.4,
    });
    assert.equal(page.radars.length, 200);
    assert.equal(page.meta.limited, true);
    assert.ok(page.meta.total_candidates > 200);
  });

  it("naive replace swaps in-bounds ids; upsert does not", () => {
    const all = buildFixtureRadars({ count: 420 });
    const q1 = {
      lat: 49.2,
      lon: 5.8,
      min_lat: 49.0,
      max_lat: 49.4,
      min_lon: 5.6,
      max_lon: 6.0,
    };
    const q2 = {
      lat: 49.35,
      lon: 6.0,
      min_lat: 49.15,
      max_lat: 49.55,
      min_lon: 5.8,
      max_lon: 6.2,
    };
    const p1 = selectFixturePayload(all, q1);
    const p2 = selectFixturePayload(all, q2);
    const b2 = padBounds({
      minLat: q2.min_lat,
      maxLat: q2.max_lat,
      minLon: q2.min_lon,
      maxLon: q2.max_lon,
    });

    // Naive full replace (old bug): in-bounds ids from p1 can vanish.
    const naiveIds = new Set(p2.radars.map((r) => r.id));
    const naiveMissing = p1.radars.filter(
      (r) =>
        r.lat >= b2.minLat &&
        r.lat <= b2.maxLat &&
        r.lon >= b2.minLon &&
        r.lon <= b2.maxLon &&
        !naiveIds.has(r.id),
    );
    assert.ok(
      naiveMissing.length > 0,
      "fixture must reproduce the swap bug under naive replace",
    );

    const store = createRadarViewportStore();
    let gen = beginRequest(store);
    upsertPayload(store, p1, {
      generation: gen,
      bounds: {
        minLat: q1.min_lat,
        maxLat: q1.max_lat,
        minLon: q1.min_lon,
        maxLon: q1.max_lon,
      },
    });
    gen = beginRequest(store);
    upsertPayload(store, p2, {
      generation: gen,
      bounds: {
        minLat: q2.min_lat,
        maxLat: q2.max_lat,
        minLon: q2.min_lon,
        maxLon: q2.max_lon,
      },
    });
    const snap = storeSnapshot(store, b2);
    const stableBefore = p1.radars
      .filter(
        (r) =>
          r.lat >= b2.minLat &&
          r.lat <= b2.maxLat &&
          r.lon >= b2.minLon &&
          r.lon <= b2.maxLon,
      )
      .map((r) => r.id);
    assert.deepEqual(
      missingStableIds(stableBefore, snap.radars, b2),
      [],
      "upsert must keep every still-in-bounds radar",
    );
  });

  it("pan/zoom sequence keeps overlapping ids", () => {
    const all = buildFixtureRadars({ count: 420 });
    const result = simulatePanZoomStability(all);
    assert.equal(result.ok, true, `missing: ${result.pairwiseMissing}`);
  });
});
