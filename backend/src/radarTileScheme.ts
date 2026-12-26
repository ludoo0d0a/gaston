/**
 * Tile scheme constants shared by Worker R2 paths (mirrors scripts/tiles/tileScheme.mjs).
 */

export const TILE_SCHEME = "geohash";
export const TILE_PRECISION = 5;
export const TILE_SPLIT_PRECISION = 6;
export const MAX_RADARS_PER_TILE = 200;
export const R2_PREFIX = "radar-tiles/v2";

export function manifestObjectKey(): string {
  return `${R2_PREFIX}/manifest.json`;
}

export function cellObjectKey(version: string, cell: string): string {
  return `${R2_PREFIX}/${encodeURIComponent(version)}/cells/${encodeURIComponent(cell)}.json`;
}
