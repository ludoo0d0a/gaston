/**
 * R2 key scheme for French fuel station tiles.
 * Prefix isolated from IRVE (`stations/irve-fr/v1/`) and radar tiles.
 */
import { createHash } from "node:crypto";
import { encodeGeohash } from "../../ingest/lib/geohash.mjs";

export const FUEL_FR_PREFIX = "stations/fuel-fr/v1";
/** Geohash-4 ≈ 20–30 stations/tile across FR (~350–500 tiles vs ~5.7k at precision 5). */
export const FUEL_FR_PRECISION = 4;
export const BRANDS_OBJECT_KEY = `${FUEL_FR_PREFIX}/brands.json`;
export const MANIFEST_OBJECT_KEY = `${FUEL_FR_PREFIX}/manifest.json`;

export function cellObjectKey(cell) {
  return `${FUEL_FR_PREFIX}/${cell}.json`;
}

export function hashTilePayload(stations) {
  const canonical = JSON.stringify(stations);
  return createHash("sha256").update(canonical).digest("hex").slice(0, 16);
}

export function cellForStation(lat, lon, precision = FUEL_FR_PRECISION) {
  return encodeGeohash(lat, lon, precision);
}

export function partitionStationsByCell(stations, precision = FUEL_FR_PRECISION) {
  const map = new Map();
  for (const s of stations) {
    const cell = cellForStation(s.lat, s.lon, precision);
    if (!map.has(cell)) map.set(cell, []);
    map.get(cell).push(s);
  }
  return map;
}
