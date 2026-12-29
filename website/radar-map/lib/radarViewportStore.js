/**
 * Incremental radar viewport store (GAS-23).
 *
 * The public API returns ≤200 radars closest to the request center. Replacing
 * the whole map payload on every pan/zoom made in-bounds radars swap and blink.
 * This store upserts by stable id, prunes only outside the padded bounds, and
 * ignores stale / failed responses so newer data is never erased.
 */

/** Soft cap for in-memory radars (viewport + margin + recent pans). */
export const DEFAULT_MAX_RADARS = 800;

/**
 * @typedef {{ minLat: number, maxLat: number, minLon: number, maxLon: number }} Bounds
 * @typedef {{
 *   radars: Map<string, object>,
 *   approaches: Map<string, object>,
 *   corridors: Map<string, object>,
 *   loadedAreas: Map<string, { bounds: Bounds, limited: boolean, provider: string, at: number }>,
 *   failedAreas: Set<string>,
 *   meta: object|null,
 *   provider: string,
 *   generation: number,
 *   maxRadars: number,
 * }} RadarViewportStore
 */

/**
 * @param {{ maxRadars?: number }} [opts]
 * @returns {RadarViewportStore}
 */
export function createRadarViewportStore(opts = {}) {
  return {
    radars: new Map(),
    approaches: new Map(),
    corridors: new Map(),
    loadedAreas: new Map(),
    failedAreas: new Set(),
    meta: null,
    provider: "",
    generation: 0,
    maxRadars: opts.maxRadars ?? DEFAULT_MAX_RADARS,
  };
}

/** @param {Bounds} bounds @param {number} [padFrac] */
export function padBounds(bounds, padFrac = 0.08) {
  const dLat = (bounds.maxLat - bounds.minLat) * padFrac;
  const dLon = (bounds.maxLon - bounds.minLon) * padFrac;
  return {
    minLat: bounds.minLat - dLat,
    maxLat: bounds.maxLat + dLat,
    minLon: bounds.minLon - dLon,
    maxLon: bounds.maxLon + dLon,
  };
}

/** @param {{ lat: number, lon: number }} point @param {Bounds} bounds */
export function pointInBounds(point, bounds) {
  return (
    point.lat >= bounds.minLat &&
    point.lat <= bounds.maxLat &&
    point.lon >= bounds.minLon &&
    point.lon <= bounds.maxLon
  );
}

/** True when outer fully contains inner. */
export function boundsContain(outer, inner) {
  return (
    outer.minLat <= inner.minLat &&
    outer.maxLat >= inner.maxLat &&
    outer.minLon <= inner.minLon &&
    outer.maxLon >= inner.maxLon
  );
}

/**
 * Coarse area key for coverage / retry tracking (not for radar identity).
 * @param {Bounds} bounds
 * @param {string} [provider]
 */
export function areaKey(bounds, provider = "") {
  const round = (n, p) => Math.round(n * p) / p;
  // ~0.02° ≈ 2 km — groups nearby viewports without exploding key count.
  const p = 50;
  return [
    round(bounds.minLat, p),
    round(bounds.maxLat, p),
    round(bounds.minLon, p),
    round(bounds.maxLon, p),
    `p=${provider || ""}`,
  ].join("|");
}

/** Stable corridor map key (dedupe tile-edge duplicates). */
export function corridorKey(c) {
  if (c?.approach_id) return String(c.approach_id);
  return `${c?.radar_id || "?"}::${JSON.stringify(c?.coordinates?.[0] || [])}`;
}

/** @param {RadarViewportStore} store */
export function beginRequest(store) {
  store.generation += 1;
  return store.generation;
}

/**
 * Clear everything when the provider filter changes (takes effect at once).
 * @param {RadarViewportStore} store
 * @param {string} provider
 */
export function resetForProvider(store, provider) {
  store.radars.clear();
  store.approaches.clear();
  store.corridors.clear();
  store.loadedAreas.clear();
  store.failedAreas.clear();
  store.meta = null;
  store.provider = provider || "";
}

/**
 * Whether the current viewport still needs a network fetch.
 * Non-limited loaded areas that cover the bounds are reused (fewer API calls).
 * Limited areas always refetch on move so newly visible zones can fill in,
 * while upsert keeps already-shown radars stable.
 * @param {RadarViewportStore} store
 * @param {Bounds} bounds
 * @param {string} [provider]
 */
export function shouldFetchViewport(store, bounds, provider = "") {
  const p = provider || "";
  if ((store.provider || "") !== p) return true;
  const key = areaKey(bounds, p);
  if (store.failedAreas.has(key)) return true;

  for (const area of store.loadedAreas.values()) {
    if ((area.provider || "") !== p) continue;
    if (area.limited) continue;
    if (boundsContain(area.bounds, bounds)) return false;
  }
  return true;
}

/**
 * Merge a successful API/cache payload into the store, then prune to padded bounds.
 * Stale generations are ignored so a late response never erases newer data.
 *
 * @param {RadarViewportStore} store
 * @param {object} payload
 * @param {{
 *   generation: number,
 *   bounds: Bounds,
 *   provider?: string,
 *   markLoaded?: boolean,
 * }} opts
 * @returns {{ applied: boolean, reason?: string }}
 */
export function upsertPayload(store, payload, opts) {
  const { generation, bounds, provider = "", markLoaded = true } = opts;
  if (generation !== store.generation) {
    return { applied: false, reason: "stale" };
  }
  if (!payload || typeof payload !== "object") {
    return { applied: false, reason: "empty" };
  }

  const p = provider || "";
  if ((store.provider || "") !== p) {
    resetForProvider(store, p);
  }

  for (const r of payload.radars || []) {
    if (!r?.id) continue;
    store.radars.set(String(r.id), r);
  }
  for (const a of payload.approaches || []) {
    if (!a?.id) continue;
    store.approaches.set(String(a.id), a);
  }
  for (const c of payload.danger_corridors || []) {
    const key = corridorKey(c);
    if (!key) continue;
    store.corridors.set(key, c);
  }

  if (payload.meta) {
    store.meta = {
      ...(store.meta || {}),
      ...payload.meta,
      // Keep count fields derived from the store snapshot, not the last page.
      count_radars: undefined,
      count_approaches: undefined,
    };
  }

  if (markLoaded) {
    const key = areaKey(bounds, p);
    store.failedAreas.delete(key);
    store.loadedAreas.set(key, {
      bounds: { ...bounds },
      limited: Boolean(payload.meta?.limited),
      provider: p,
      at: Date.now(),
    });
    // Bound loaded-area map growth.
    if (store.loadedAreas.size > 48) {
      const oldest = [...store.loadedAreas.entries()].sort(
        (a, b) => (a[1].at || 0) - (b[1].at || 0),
      );
      for (let i = 0; i < oldest.length - 40; i++) {
        store.loadedAreas.delete(oldest[i][0]);
      }
    }
  }

  pruneOutsideBounds(store, padBounds(bounds));
  enforceMemoryCap(store, bounds);
  return { applied: true };
}

/**
 * Record a failed area so a later move retries it; keep what is already shown.
 * @param {RadarViewportStore} store
 * @param {Bounds} bounds
 * @param {string} [provider]
 * @param {number} generation
 */
export function markAreaFailed(store, bounds, provider, generation) {
  if (generation !== store.generation) return;
  store.failedAreas.add(areaKey(bounds, provider || ""));
}

/**
 * Remove radars (and orphan approaches/corridors) outside bounds.
 * @param {RadarViewportStore} store
 * @param {Bounds} bounds
 */
export function pruneOutsideBounds(store, bounds) {
  const keepRadarIds = new Set();
  for (const [id, r] of store.radars) {
    if (pointInBounds(r, bounds)) keepRadarIds.add(id);
    else store.radars.delete(id);
  }
  for (const [id, a] of store.approaches) {
    if (!keepRadarIds.has(String(a.radar_id))) store.approaches.delete(id);
  }
  for (const [key, c] of store.corridors) {
    if (!keepRadarIds.has(String(c.radar_id))) store.corridors.delete(key);
  }
}

/**
 * If over maxRadars, drop farthest from center that are outside the tight bounds first.
 * @param {RadarViewportStore} store
 * @param {Bounds} tightBounds
 */
export function enforceMemoryCap(store, tightBounds) {
  if (store.radars.size <= store.maxRadars) return;
  const center = {
    lat: (tightBounds.minLat + tightBounds.maxLat) / 2,
    lon: (tightBounds.minLon + tightBounds.maxLon) / 2,
  };
  const ranked = [...store.radars.values()]
    .map((r) => ({
      id: String(r.id),
      dist: haversineKm(center.lat, center.lon, r.lat, r.lon),
      inside: pointInBounds(r, tightBounds),
    }))
    .sort((a, b) => {
      // Prefer dropping outside-viewport first, then farthest.
      if (a.inside !== b.inside) return a.inside ? 1 : -1;
      return b.dist - a.dist;
    });

  let overflow = store.radars.size - store.maxRadars;
  for (const row of ranked) {
    if (overflow <= 0) break;
    // Never drop a radar still inside the tight viewport while limited sampling
    // is in play — stability over completeness at the edge of the cap.
    if (row.inside) continue;
    store.radars.delete(row.id);
    overflow -= 1;
  }
  // Sync dependents.
  const keep = new Set(store.radars.keys());
  for (const [id, a] of store.approaches) {
    if (!keep.has(String(a.radar_id))) store.approaches.delete(id);
  }
  for (const [key, c] of store.corridors) {
    if (!keep.has(String(c.radar_id))) store.corridors.delete(key);
  }
}

/**
 * Build the render payload for the current store (optionally clipped to bounds).
 * @param {RadarViewportStore} store
 * @param {Bounds} [bounds]
 */
export function storeSnapshot(store, bounds) {
  let radars = [...store.radars.values()];
  if (bounds) {
    radars = radars.filter((r) => pointInBounds(r, bounds));
  }
  const radarIds = new Set(radars.map((r) => String(r.id)));
  const approaches = [...store.approaches.values()].filter((a) =>
    radarIds.has(String(a.radar_id)),
  );
  const danger_corridors = [...store.corridors.values()].filter((c) =>
    radarIds.has(String(c.radar_id)),
  );

  // Stable order: by id — display layer may re-sort by distance.
  radars.sort((a, b) => String(a.id).localeCompare(String(b.id)));

  const limitedAreas = [...store.loadedAreas.values()].some(
    (a) => a.limited && (a.provider || "") === (store.provider || ""),
  );

  return {
    radars,
    approaches,
    danger_corridors,
    meta: {
      ...(store.meta || {}),
      count_radars: radars.length,
      count_approaches: approaches.length,
      limited: Boolean(store.meta?.limited) || limitedAreas,
      source: store.meta?.source,
      attribution: store.meta?.attribution,
      category_legend: store.meta?.category_legend,
      dataset_version: store.meta?.dataset_version,
      note: store.meta?.note,
      limit: store.meta?.limit,
      total_candidates: store.meta?.total_candidates,
    },
  };
}

/** @param {object} snapshot */
export function radarIdsOf(snapshot) {
  return new Set((snapshot?.radars || []).map((r) => String(r.id)));
}

/**
 * Ids that were visible before a move and remain inside afterBounds must still
 * be present after the upsert (no blink / swap).
 * @param {Iterable<string>} beforeIds
 * @param {Iterable<object>} afterRadars
 * @param {Bounds} afterBounds
 */
export function missingStableIds(beforeIds, afterRadars, afterBounds) {
  const after = new Set(
    [...afterRadars]
      .filter((r) => pointInBounds(r, afterBounds))
      .map((r) => String(r.id)),
  );
  const missing = [];
  for (const id of beforeIds) {
    // Only require stability for ids that still geometrically belong.
    // Callers pass before-ids already filtered to the overlap region.
    if (!after.has(String(id))) missing.push(String(id));
  }
  return missing;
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
