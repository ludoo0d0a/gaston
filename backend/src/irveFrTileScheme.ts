/** R2 key helpers for French IRVE station tiles (mirrors scripts/stations/irve-fr/tileScheme.mjs). */

export const IRVE_FR_R2_PREFIX = "stations/irve-fr/v1";
export const IRVE_FR_TILE_PRECISION = 5;

export function irveFrManifestObjectKey(): string {
  return `${IRVE_FR_R2_PREFIX}/manifest.json`;
}

export function irveFrCellObjectKey(cell: string): string {
  return `${IRVE_FR_R2_PREFIX}/cells/${encodeURIComponent(cell)}.json`;
}
