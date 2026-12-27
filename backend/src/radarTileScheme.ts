/**
 * Tile scheme constants shared by Worker R2 paths (mirrors scripts/tiles/tileScheme.mjs).
 *
 * Cells live at a **stable** key (no dataset version in the path) so hash-diff
 * republishes that bump `manifest.version` do not orphan unchanged tiles.
 * Legacy versioned keys remain readable as a fallback during migration.
 */

export const TILE_SCHEME = "geohash";
export const TILE_PRECISION = 5;
export const TILE_SPLIT_PRECISION = 6;
export const MAX_RADARS_PER_TILE = 200;
export const R2_PREFIX = "radar-tiles/v2";
/** Manifest flag: cells are at {@link cellObjectKey} (stable), not under `{version}/`. */
export const CELL_KEY_SCHEME_STABLE = "stable-v1";

export function manifestObjectKey(): string {
  return `${R2_PREFIX}/manifest.json`;
}

/** Stable cell object key — preferred read/write path. */
export function cellObjectKey(cell: string): string {
  return `${R2_PREFIX}/cells/${encodeURIComponent(cell)}.json`;
}

/** Legacy versioned cell key (pre stable-v1). */
export function cellObjectKeyVersioned(version: string, cell: string): string {
  return `${R2_PREFIX}/${encodeURIComponent(version)}/cells/${encodeURIComponent(cell)}.json`;
}

/**
 * R2 keys to try for one cell: stable first, then current version, then
 * fallback versions (hash-diff orphan recovery).
 */
export function cellKeysForLookup(
  cell: string,
  version: string,
  fallbackVersions: string[] = [],
): string[] {
  const keys = [cellObjectKey(cell), cellObjectKeyVersioned(version, cell)];
  for (const v of fallbackVersions) {
    if (!v || v === version) continue;
    keys.push(cellObjectKeyVersioned(v, cell));
  }
  return keys;
}
