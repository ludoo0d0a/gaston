/**
 * Fixture radar-map API — simulates ≤200 closest-to-center sampling.
 * Used by local browser harness when the authenticated Worker is unavailable.
 */

import { createRadarViewportStore, upsertPayload, beginRequest, storeSnapshot, padBounds } from "./radarViewportStore.js";

/** Dense grid so a wide viewport hits the 200 cap (blink repro without upsert). */
export function buildFixtureRadars({
  count = 420,
  minLat = 48.9,
  maxLat = 49.7,
  minLon = 5.4,
  maxLon = 6.4,
} = {}) {
  const radars = [];
  const cols = Math.ceil(Math.sqrt(count));
  const rows = Math.ceil(count / cols);
  for (let i = 0; i < count; i++) {
    const c = i % cols;
    const r = Math.floor(i / cols);
    const lat = minLat + ((r + 0.5) / rows) * (maxLat - minLat);
    const lon = minLon + ((c + 0.5) / cols) * (maxLon - minLon);
    const id = `fixture_radar_${String(i).padStart(4, "0")}`;
    // Sprinkle unknown speeds so GAS-26 "- km/h" / "-" badge can be checked.
    const vma = i % 17 === 0 ? null : 80 + (i % 5) * 10;
    radars.push({
      id,
      lat,
      lon,
      vma,
      type: "fixe",
      country: "FR",
      source: "fixture",
      bidirectional: i % 3 === 0,
      danger_radius_m: 300,
      category: { id: "fixe", label: "Fixe", color: "#c62828" },
      props: { commune: `Ville-${i % 20}` },
    });
  }
  return radars;
}

function haversineKm(lat1, lon1, lat2, lon2) {
  const R = 6371;
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

/**
 * Same selection rule as the public Worker: ≤limit closest to center, optional bbox filter.
 */
export function selectFixturePayload(allRadars, query, { limit = 200 } = {}) {
  const lat = Number(query.lat);
  const lon = Number(query.lon);
  const minLat = query.min_lat != null ? Number(query.min_lat) : null;
  const maxLat = query.max_lat != null ? Number(query.max_lat) : null;
  const minLon = query.min_lon != null ? Number(query.min_lon) : null;
  const maxLon = query.max_lon != null ? Number(query.max_lon) : null;
  const provider = query.provider || "";

  let pool = allRadars;
  if (minLat != null && maxLat != null && minLon != null && maxLon != null) {
    pool = pool.filter(
      (r) =>
        r.lat >= minLat &&
        r.lat <= maxLat &&
        r.lon >= minLon &&
        r.lon <= maxLon,
    );
  }
  if (provider) {
    pool = pool.filter((r) => (r.source || "") === provider);
  }

  const ranked = pool
    .map((r) => ({
      ...r,
      distance_km:
        Math.round(haversineKm(lat, lon, r.lat, r.lon) * 1000) / 1000,
    }))
    .sort((a, b) => a.distance_km - b.distance_km);

  const selected = ranked.slice(0, limit);
  const limited = ranked.length > limit;
  const approaches = selected.map((r) => ({
    id: `ap:${r.id}:leg0`,
    radar_id: r.id,
    coordinates: [
      [r.lon - 0.002, r.lat - 0.001],
      [r.lon, r.lat],
    ],
    distance_m: 180,
    approach_bearing_deg: 45,
    name: "Fixture Rd",
    ref: "D000",
  }));
  const danger_corridors = approaches.map((a) => {
    const r = selected.find((x) => x.id === a.radar_id);
    const lon = r.lon;
    const lat = r.lat;
    return {
      radar_id: r.id,
      approach_id: a.id,
      half_width_m: 35,
      coordinates: [
        [lon - 0.0015, lat - 0.001],
        [lon + 0.0015, lat - 0.001],
        [lon + 0.0015, lat + 0.001],
        [lon - 0.0015, lat + 0.001],
        [lon - 0.0015, lat - 0.001],
      ],
    };
  });

  return {
    radars: selected,
    approaches,
    danger_corridors,
    meta: {
      count_radars: selected.length,
      count_approaches: approaches.length,
      limit,
      limited,
      total_candidates: ranked.length,
      attribution: ["© fixture"],
      category_legend: [{ id: "fixe", label: "Fixe", color: "#c62828" }],
      dataset_version: "fixture-v1",
      source: "fixture",
      note: limited
        ? "Fixture limited to 200 — client must upsert stably."
        : undefined,
    },
  };
}

/**
 * Simulate a pan/zoom sequence against the store (no browser).
 * Returns whether any in-bounds id vanished between steps.
 */
export function simulatePanZoomStability(allRadars) {
  const store = createRadarViewportStore();
  const steps = [
    { lat: 49.2, lon: 5.8, min_lat: 49.0, max_lat: 49.4, min_lon: 5.6, max_lon: 6.0 },
    { lat: 49.35, lon: 6.0, min_lat: 49.15, max_lat: 49.55, min_lon: 5.8, max_lon: 6.2 },
    { lat: 49.35, lon: 6.0, min_lat: 49.25, max_lat: 49.45, min_lon: 5.9, max_lon: 6.1 },
    { lat: 49.1, lon: 5.7, min_lat: 48.95, max_lat: 49.25, min_lon: 5.55, max_lon: 5.85 },
  ];
  const violations = [];
  let prevOverlapIds = new Set();

  for (const step of steps) {
    const bounds = {
      minLat: step.min_lat,
      maxLat: step.max_lat,
      minLon: step.min_lon,
      maxLon: step.max_lon,
    };
    const gen = beginRequest(store);
    const page = selectFixturePayload(allRadars, step, { limit: 200 });
    upsertPayload(store, page, { generation: gen, bounds, provider: "" });
    const snap = storeSnapshot(store, padBounds(bounds));
    const ids = new Set(snap.radars.map((r) => r.id));
    for (const id of prevOverlapIds) {
      if (!ids.has(id)) violations.push({ step, missing: id });
    }
    // Next step: ids that remain geometrically inside the next padded bounds
    // are computed by the caller loop via prevOverlapIds refresh below.
    prevOverlapIds = ids;
  }

  // Stronger check: re-run pairwise with geometric overlap filter.
  const pairwise = [];
  let prevSnap = null;
  let prevBounds = null;
  const store2 = createRadarViewportStore();
  for (const step of steps) {
    const bounds = {
      minLat: step.min_lat,
      maxLat: step.max_lat,
      minLon: step.min_lon,
      maxLon: step.max_lon,
    };
    const padded = padBounds(bounds);
    const gen = beginRequest(store2);
    upsertPayload(store2, selectFixturePayload(allRadars, step), {
      generation: gen,
      bounds,
      provider: "",
    });
    const snap = storeSnapshot(store2, padded);
    if (prevSnap && prevBounds) {
      const afterIds = new Set(snap.radars.map((r) => r.id));
      for (const r of prevSnap.radars) {
        if (
          r.lat >= padded.minLat &&
          r.lat <= padded.maxLat &&
          r.lon >= padded.minLon &&
          r.lon <= padded.maxLon &&
          !afterIds.has(r.id)
        ) {
          pairwise.push(r.id);
        }
      }
    }
    prevSnap = snap;
    prevBounds = padded;
  }

  return { violations, pairwiseMissing: pairwise, ok: pairwise.length === 0 };
}
