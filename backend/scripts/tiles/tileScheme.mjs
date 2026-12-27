/**
 * Radar tile scheme: geohash-5 primary; split to geohash-6 when > MAX_RADARS_PER_TILE.
 * R2 layout:
 *   radar-tiles/v2/manifest.json
 *   radar-tiles/v2/cells/{cell}.json          ← stable (hash-diff safe)
 *   radar-tiles/v2/{version}/cells/{cell}.json ← legacy (read fallback only)
 */
import { createHash } from "node:crypto";
import { encodeGeohash } from "../ingest/lib/geohash.mjs";

export const TILE_SCHEME = "geohash";
export const TILE_PRECISION = 5;
export const TILE_SPLIT_PRECISION = 6;
export const MAX_RADARS_PER_TILE = 200;
export const R2_PREFIX = "radar-tiles/v2";
export const CELL_KEY_SCHEME_STABLE = "stable-v1";

export function cellForPoint(lat, lon, precision = TILE_PRECISION) {
  return encodeGeohash(lat, lon, precision);
}

export function manifestObjectKey() {
  return `${R2_PREFIX}/manifest.json`;
}

/** Stable cell key — preferred. (version arg ignored if passed for back-compat.) */
export function cellObjectKey(cellOrVersion, maybeCell) {
  const cell = maybeCell == null ? cellOrVersion : maybeCell;
  return `${R2_PREFIX}/cells/${encodeURIComponent(cell)}.json`;
}

/** Legacy versioned cell key (pre stable-v1). */
export function cellObjectKeyVersioned(version, cell) {
  return `${R2_PREFIX}/${encodeURIComponent(version)}/cells/${encodeURIComponent(cell)}.json`;
}

/** Stable SHA-256 of canonical JSON (sorted object keys at top level of payload body). */
export function hashTilePayload(payload) {
  const body = {
    cell: payload.cell,
    precision: payload.precision,
    radars: payload.radars,
    approaches: payload.approaches,
  };
  const json = JSON.stringify(body);
  return createHash("sha256").update(json).digest("hex");
}

/**
 * Bucket radars into geohash-5 cells; split any cell with > MAX into geohash-6 children.
 * @returns {{ cells: Map<string, object[]>, splitOf: Map<string, string[]> }}
 */
export function assignRadarsToCells(radars) {
  /** @type {Map<string, object[]>} */
  const by5 = new Map();
  for (const r of radars) {
    if (r == null || !Number.isFinite(r.lat) || !Number.isFinite(r.lon)) continue;
    if (r.disabled === true) continue;
    const cell = cellForPoint(r.lat, r.lon, TILE_PRECISION);
    if (!by5.has(cell)) by5.set(cell, []);
    by5.get(cell).push(r);
  }

  /** @type {Map<string, object[]>} */
  const cells = new Map();
  /** @type {Map<string, string[]>} */
  const splitOf = new Map();

  for (const [cell5, list] of by5) {
    if (list.length <= MAX_RADARS_PER_TILE) {
      cells.set(cell5, list);
      continue;
    }
    const children = new Map();
    for (const r of list) {
      const c6 = cellForPoint(r.lat, r.lon, TILE_SPLIT_PRECISION);
      if (!children.has(c6)) children.set(c6, []);
      children.get(c6).push(r);
    }
    // If a child is still oversized, keep it (rare) — response assembly still caps at 200.
    const childKeys = [];
    for (const [c6, childList] of children) {
      cells.set(c6, childList);
      childKeys.push(c6);
    }
    splitOf.set(cell5, childKeys.sort());
  }
  return { cells, splitOf };
}

export function buildEmptyManifest(version, { generatedAt = new Date().toISOString() } = {}) {
  return {
    scheme: TILE_SCHEME,
    precision: TILE_PRECISION,
    split_precision: TILE_SPLIT_PRECISION,
    max_radars_per_tile: MAX_RADARS_PER_TILE,
    cell_key_scheme: CELL_KEY_SCHEME_STABLE,
    version,
    previous_version: null,
    generated_at: generatedAt,
    counts: { radars: 0, approaches: 0, tiles: 0, by_country: {} },
    tiles: [],
    split: {},
  };
}
