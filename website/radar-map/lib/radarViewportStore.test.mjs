import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  areaKey,
  beginRequest,
  boundsContain,
  corridorKey,
  createRadarViewportStore,
  markAreaFailed,
  missingStableIds,
  padBounds,
  pointInBounds,
  pruneOutsideBounds,
  radarIdsOf,
  resetForProvider,
  shouldFetchViewport,
  storeSnapshot,
  upsertPayload,
} from "./radarViewportStore.js";

function radar(id, lat, lon, extra = {}) {
  return { id, lat, lon, source: "fixture", ...extra };
}

function payload(radars, extra = {}) {
  return {
    radars,
    approaches: (extra.approaches || []).map((a) => ({
      id: a.id,
      radar_id: a.radar_id,
      coordinates: a.coordinates || [
        [a.lon ?? 0, a.lat ?? 0],
        [a.lon ?? 0.01, a.lat ?? 0.01],
      ],
      ...a,
    })),
    danger_corridors: (extra.corridors || []).map((c) => ({
      radar_id: c.radar_id,
      approach_id: c.approach_id,
      coordinates: c.coordinates || [
        [0, 0],
        [0.01, 0],
        [0.01, 0.01],
        [0, 0.01],
        [0, 0],
      ],
      half_width_m: 35,
      ...c,
    })),
    meta: {
      limited: false,
      count_radars: radars.length,
      attribution: ["© fixture"],
      category_legend: [{ id: "fixe", label: "Fixe", color: "#c62828" }],
      dataset_version: "test-v1",
      ...extra.meta,
    },
  };
}

const BOX_A = { minLat: 49.0, maxLat: 49.5, minLon: 5.5, maxLon: 6.0 };
const BOX_B = { minLat: 49.2, maxLat: 49.7, minLon: 5.7, maxLon: 6.2 }; // overlap east
const BOX_IN = { minLat: 49.15, maxLat: 49.35, minLon: 5.65, maxLon: 5.85 }; // zoom in

describe("radarViewportStore smart upsert", () => {
  it("adds new radars and keeps existing ones (pan / zoom out)", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("a", 49.2, 5.7), radar("b", 49.3, 5.8)]),
      { generation: gen, bounds: BOX_A },
    );
    const before = radarIdsOf(storeSnapshot(store));
    const gen2 = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("b", 49.3, 5.8), radar("c", 49.4, 5.9)]),
      { generation: gen2, bounds: BOX_B },
    );
    const snap = storeSnapshot(store, padBounds(BOX_B));
    const ids = radarIdsOf(snap);
    assert.ok(ids.has("b"), "overlap radar kept");
    assert.ok(ids.has("c"), "new area radar added");
    // a may fall outside padded BOX_B and be pruned — that is correct.
    const stillInOverlap = missingStableIds(
      [...before].filter((id) => {
        const r = store.radars.get(id) || { id, lat: 49.3, lon: 5.8 };
        // use original positions for a/b
        const pos =
          id === "a"
            ? { lat: 49.2, lon: 5.7 }
            : id === "b"
              ? { lat: 49.3, lon: 5.8 }
              : null;
        return pos && pointInBounds(pos, padBounds(BOX_B));
      }),
      snap.radars,
      padBounds(BOX_B),
    );
    assert.deepEqual(stillInOverlap, []);
  });

  it("removes only radars outside bounds on zoom in", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([
        radar("in", 49.25, 5.75),
        radar("out", 49.45, 5.95),
      ]),
      { generation: gen, bounds: BOX_A },
    );
    pruneOutsideBounds(store, BOX_IN);
    const ids = radarIdsOf(storeSnapshot(store));
    assert.ok(ids.has("in"));
    assert.equal(ids.has("out"), false);
  });

  it("never drops an in-bounds radar across overlapping upserts (no blink)", () => {
    const store = createRadarViewportStore();
    let gen = beginRequest(store);
    const first = payload([
      radar("keep-1", 49.25, 5.75),
      radar("keep-2", 49.28, 5.78),
      radar("edge", 49.48, 5.98),
    ]);
    upsertPayload(store, first, { generation: gen, bounds: BOX_A });
    const beforeIds = [...radarIdsOf(storeSnapshot(store, BOX_A))];

    // Simulated limited sample centered further east — different 200-set.
    gen = beginRequest(store);
    upsertPayload(
      store,
      payload(
        [
          radar("keep-2", 49.28, 5.78),
          radar("new-east", 49.5, 6.1),
          radar("other", 49.55, 6.15),
        ],
        { meta: { limited: true, total_candidates: 500, limit: 200 } },
      ),
      { generation: gen, bounds: BOX_B },
    );

    const afterBounds = padBounds(BOX_B);
    const after = storeSnapshot(store);
    const stableBefore = beforeIds.filter((id) => {
      const r = first.radars.find((x) => x.id === id);
      return r && pointInBounds(r, afterBounds);
    });
    assert.deepEqual(
      missingStableIds(stableBefore, after.radars, afterBounds),
      [],
    );
    assert.ok(radarIdsOf(after).has("new-east"));
  });

  it("removes corridors with their radar on prune (GAS-25 lockstep)", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("in", 49.25, 5.75), radar("out", 49.45, 5.95)], {
        approaches: [
          { id: "ap:in", radar_id: "in", lat: 49.25, lon: 5.75 },
          { id: "ap:out", radar_id: "out", lat: 49.45, lon: 5.95 },
        ],
        corridors: [
          { radar_id: "in", approach_id: "ap:in" },
          { radar_id: "out", approach_id: "ap:out" },
        ],
      }),
      { generation: gen, bounds: BOX_A },
    );
    pruneOutsideBounds(store, BOX_IN);
    assert.ok(store.radars.has("in"));
    assert.equal(store.radars.has("out"), false);
    assert.ok(store.approaches.has("ap:in"));
    assert.equal(store.approaches.has("ap:out"), false);
    assert.ok(store.corridors.has("ap:in"));
    assert.equal(store.corridors.has("ap:out"), false);
  });

  it("dedupes radars and corridors by stable ids (tile edges)", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    const corridor = {
      radar_id: "r1",
      approach_id: "ap:r1:leg0",
      coordinates: [
        [5.7, 49.2],
        [5.71, 49.2],
        [5.71, 49.21],
        [5.7, 49.21],
        [5.7, 49.2],
      ],
    };
    upsertPayload(
      store,
      payload([radar("r1", 49.2, 5.7)], {
        approaches: [
          { id: "ap:r1:leg0", radar_id: "r1", lat: 49.2, lon: 5.7 },
        ],
        corridors: [corridor],
      }),
      { generation: gen, bounds: BOX_A },
    );
    const gen2 = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("r1", 49.2, 5.7, { vma: 90 })], {
        approaches: [
          { id: "ap:r1:leg0", radar_id: "r1", lat: 49.2, lon: 5.7 },
        ],
        corridors: [{ ...corridor }],
      }),
      { generation: gen2, bounds: BOX_A },
    );
    assert.equal(store.radars.size, 1);
    assert.equal(store.approaches.size, 1);
    assert.equal(store.corridors.size, 1);
    assert.equal(store.radars.get("r1").vma, 90);
    assert.equal(corridorKey(corridor), "ap:r1:leg0");
  });

  it("ignores out-of-order (stale) responses", () => {
    const store = createRadarViewportStore();
    const genOld = beginRequest(store);
    const genNew = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("new", 49.25, 5.75)]),
      { generation: genNew, bounds: BOX_A },
    );
    const late = upsertPayload(
      store,
      payload([radar("old", 49.25, 5.75)]),
      { generation: genOld, bounds: BOX_A },
    );
    assert.equal(late.applied, false);
    assert.equal(late.reason, "stale");
    assert.ok(store.radars.has("new"));
    assert.equal(store.radars.has("old"), false);
  });

  it("keeps shown data when an area fails, and retries later", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("kept", 49.25, 5.75)]),
      { generation: gen, bounds: BOX_A },
    );
    const gen2 = beginRequest(store);
    markAreaFailed(store, BOX_B, "", gen2);
    assert.ok(store.radars.has("kept"));
    assert.equal(shouldFetchViewport(store, BOX_B, ""), true);
    // Successful load clears the failed mark.
    upsertPayload(
      store,
      payload([radar("east", 49.4, 6.0)]),
      { generation: gen2, bounds: BOX_B },
    );
    assert.equal(store.failedAreas.has(areaKey(BOX_B, "")), false);
    assert.ok(store.radars.has("kept") || store.radars.has("east"));
  });

  it("skips refetch when a non-limited loaded area already covers the viewport", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("a", 49.25, 5.75)], { meta: { limited: false } }),
      { generation: gen, bounds: BOX_A },
    );
    assert.equal(shouldFetchViewport(store, BOX_IN, ""), false);
    assert.equal(shouldFetchViewport(store, BOX_B, ""), true);
  });

  it("still fetches limited areas so newly visible zones can fill in", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("a", 49.25, 5.75)], {
        meta: { limited: true, total_candidates: 400, limit: 200 },
      }),
      { generation: gen, bounds: BOX_A },
    );
    assert.equal(shouldFetchViewport(store, BOX_A, ""), true);
  });

  it("applies provider filter by clearing state immediately", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("osm-1", 49.25, 5.75, { source: "osm" })]),
      { generation: gen, bounds: BOX_A, provider: "" },
    );
    resetForProvider(store, "osm");
    assert.equal(store.radars.size, 0);
    assert.equal(store.provider, "osm");
    assert.equal(shouldFetchViewport(store, BOX_A, "osm"), true);
    const gen2 = beginRequest(store);
    upsertPayload(
      store,
      payload([radar("osm-1", 49.25, 5.75)]),
      { generation: gen2, bounds: BOX_A, provider: "osm" },
    );
    assert.ok(store.radars.has("osm-1"));
  });

  it("preserves source/provenance on upsert", () => {
    const store = createRadarViewportStore();
    const gen = beginRequest(store);
    upsertPayload(
      store,
      payload([
        radar("r", 49.25, 5.75, { source: "data.gouv", country: "FR" }),
      ]),
      { generation: gen, bounds: BOX_A },
    );
    assert.equal(store.radars.get("r").source, "data.gouv");
    assert.equal(store.radars.get("r").country, "FR");
  });

  it("bounds helpers work for coverage checks", () => {
    assert.equal(boundsContain(BOX_A, BOX_IN), true);
    assert.equal(boundsContain(BOX_IN, BOX_A), false);
    assert.equal(pointInBounds({ lat: 49.25, lon: 5.75 }, BOX_A), true);
    const padded = padBounds(BOX_IN, 0.1);
    assert.ok(padded.minLat < BOX_IN.minLat);
  });
});
