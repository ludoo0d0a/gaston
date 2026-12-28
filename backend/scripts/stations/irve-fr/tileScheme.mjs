/**
 * French IRVE station tiles (geohash-5 primary; split to geohash-6 when dense).
 * R2 layout (gaston-dumps):
 *   stations/irve-fr/v1/manifest.json
 *   stations/irve-fr/v1/cells/{cell}.json
 */
import { createHash } from "node:crypto";
import { encodeGeohash } from "../../ingest/lib/geohash.mjs";

export const TILE_SCHEME = "geohash";
export const TILE_PRECISION = 5;
export const TILE_SPLIT_PRECISION = 6;
export const MAX_STATIONS_PER_TILE = 400;
export const R2_PREFIX = "stations/irve-fr/v1";
export const CELL_KEY_SCHEME_STABLE = "stable-v1";

export function cellForPoint(lat, lon, precision = TILE_PRECISION) {
  return encodeGeohash(lat, lon, precision);
}

export function manifestObjectKey() {
  return `${R2_PREFIX}/manifest.json`;
}

export function cellObjectKey(cell) {
  return `${R2_PREFIX}/cells/${encodeURIComponent(cell)}.json`;
}

export function hashTilePayload(payload) {
  const body = {
    cell: payload.cell,
    precision: payload.precision,
    stations: payload.stations,
  };
  return createHash("sha256").update(JSON.stringify(body)).digest("hex");
}

/**
 * Bucket stations into geohash-5 cells; split oversized cells to geohash-6.
 * @returns {{ cells: Map<string, object[]>, splitOf: Map<string, string[]> }}
 */
export function assignStationsToCells(stations) {
  /** @type {Map<string, object[]>} */
  const by5 = new Map();
  for (const s of stations) {
    if (s == null || !Number.isFinite(s.lat) || !Number.isFinite(s.lon)) continue;
    const cell = cellForPoint(s.lat, s.lon, TILE_PRECISION);
    if (!by5.has(cell)) by5.set(cell, []);
    by5.get(cell).push(s);
  }

  /** @type {Map<string, object[]>} */
  const cells = new Map();
  /** @type {Map<string, string[]>} */
  const splitOf = new Map();

  for (const [cell5, list] of by5) {
    if (list.length <= MAX_STATIONS_PER_TILE) {
      cells.set(cell5, list);
      continue;
    }
    const children = new Map();
    for (const s of list) {
      const c6 = cellForPoint(s.lat, s.lon, TILE_SPLIT_PRECISION);
      if (!children.has(c6)) children.set(c6, []);
      children.get(c6).push(s);
    }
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
    max_stations_per_tile: MAX_STATIONS_PER_TILE,
    cell_key_scheme: CELL_KEY_SCHEME_STABLE,
    version,
    previous_version: null,
    generated_at: generatedAt,
    counts: {
      stations: 0,
      charge_points: 0,
      tiles: 0,
    },
    tiles: [],
    split: {},
  };
}
