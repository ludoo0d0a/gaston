/**
 * Serve French fuel station R2 tiles (stations/fuel-fr/v1/).
 * Read path: R2 + caches.default + ETag — zero D1 writes.
 */

export const FUEL_FR_PREFIX = "stations/fuel-fr/v1";
/** Must match backend/scripts/stations/fuel-fr/fuelFrScheme.mjs */
export const FUEL_FR_PRECISION = 4;

export type FuelFrManifest = {
  scheme: string;
  dataset: string;
  version: string;
  generatedAt: string;
  precision: number;
  stationCount: number;
  brandedCount: number;
  brandCoveragePct: number;
  tileCount: number;
  tiles: Array<{
    cell: string;
    precision: number;
    hash: string;
    stationCount: number;
  }>;
};

type MemManifest = { manifest: FuelFrManifest; at: number };
let manifestMemory: MemManifest | null = null;
const MANIFEST_TTL_MS = 60_000;

export function clearFuelFrManifestMemory(): void {
  manifestMemory = null;
}

export function fuelFrManifestKey(): string {
  return `${FUEL_FR_PREFIX}/manifest.json`;
}

export function fuelFrCellKey(cell: string): string {
  return `${FUEL_FR_PREFIX}/${cell}.json`;
}

export async function getFuelFrManifest(
  env: Env,
): Promise<FuelFrManifest | null> {
  const now = Date.now();
  if (
    manifestMemory &&
    now - manifestMemory.at < MANIFEST_TTL_MS &&
    manifestMemory.manifest?.version
  ) {
    return manifestMemory.manifest;
  }
  const bucket = env.DUMPS;
  if (!bucket) return null;
  try {
    const obj = await bucket.get(fuelFrManifestKey());
    if (!obj) return null;
    const text = await obj.text();
    if (!text) return null;
    const manifest = JSON.parse(text) as FuelFrManifest;
    if (!manifest?.version) return null;
    manifestMemory = { manifest, at: now };
    return manifest;
  } catch {
    return null;
  }
}

export async function getFuelFrCellTile(
  env: Env,
  cell: string,
): Promise<object | null> {
  const bucket = env.DUMPS;
  if (!bucket) return null;
  try {
    const obj = await bucket.get(fuelFrCellKey(cell));
    if (!obj) return null;
    const text = await obj.text();
    return text ? (JSON.parse(text) as object) : null;
  } catch {
    return null;
  }
}

/** Edge-cache GET responses for fuel-fr tiles (Worker caches.default). */
export async function cachedFuelFrResponse(
  request: Request,
  cacheKey: string,
  build: () => Promise<Response>,
): Promise<Response> {
  const cache = caches.default;
  const keyReq = new Request(cacheKey, request);
  const hit = await cache.match(keyReq);
  if (hit) {
    const headers = new Headers(hit.headers);
    headers.set("x-gaston-cache", "hit");
    return new Response(hit.body, { status: hit.status, headers });
  }
  const fresh = await build();
  if (fresh.status === 200) {
    const toStore = fresh.clone();
    const headers = new Headers(toStore.headers);
    headers.set("x-gaston-cache", "miss");
    const stored = new Response(toStore.body, {
      status: toStore.status,
      headers,
    });
    await cache.put(keyReq, stored.clone());
    return stored;
  }
  return fresh;
}
