/**
 * Radar JSON tiles on R2 (DUMPS).
 * v1: opportunistic viewport snapshots (legacy Cache-miss fill).
 * v2: precomputed geohash cells + manifest from GitHub Actions.
 */

import {
  R2_PREFIX,
  cellKeysForLookup,
  cellObjectKey,
  manifestObjectKey,
} from "./radarTileScheme";

export type RadarTileKind = "radar-map" | "radar-roads";

/** @deprecated v1 opportunistic keys — kept for Cache-miss warm path. */
export function r2TileObjectKey(
  kind: RadarTileKind,
  version: string,
  cellsKey: string,
  extra = "",
): string {
  const safe = cellsKey.slice(0, 200).replace(/[^a-zA-Z0-9,_-]/g, "_");
  const x = encodeURIComponent(extra).slice(0, 80);
  return `radar-tiles/${kind}/${encodeURIComponent(version)}/${safe}_${x}.json`;
}

export async function getR2TileJson(
  env: Env,
  kind: RadarTileKind,
  version: string,
  cellsKey: string,
  extra = "",
): Promise<object | null> {
  const bucket = env.DUMPS;
  if (!bucket) return null;
  try {
    const obj = await bucket.get(r2TileObjectKey(kind, version, cellsKey, extra));
    if (!obj) return null;
    const text = await obj.text();
    return text ? (JSON.parse(text) as object) : null;
  } catch {
    return null;
  }
}

export async function putR2TileJson(
  env: Env,
  kind: RadarTileKind,
  version: string,
  cellsKey: string,
  extra: string,
  body: unknown,
): Promise<void> {
  const bucket = env.DUMPS;
  if (!bucket) return;
  try {
    await bucket.put(
      r2TileObjectKey(kind, version, cellsKey, extra),
      JSON.stringify(body),
      {
        httpMetadata: { contentType: "application/json; charset=utf-8" },
        customMetadata: { dataset_version: version, kind },
      },
    );
  } catch {
    /* R2 optional */
  }
}

export type RadarTilesManifest = {
  scheme: string;
  version: string;
  /** Prior dataset version — Worker may read legacy versioned cell keys from it. */
  previous_version?: string | null;
  /** `stable-v1` when cells live at radar-tiles/v2/cells/{cell}.json */
  cell_key_scheme?: string | null;
  generated_at: string;
  counts: {
    radars: number;
    approaches: number;
    tiles: number;
    by_country: Record<string, number>;
  };
  countries?: Array<Record<string, unknown>>;
  regions?: Array<Record<string, unknown>>;
  tiles: Array<{
    cell: string;
    precision: number;
    hash: string;
    radar_count: number;
    approach_count?: number;
    bytes?: number;
  }>;
  split?: Record<string, string[]>;
  github_run_url?: string | null;
};

type MemManifest = { manifest: RadarTilesManifest; at: number };
let manifestMemory: MemManifest | null = null;
const MANIFEST_TTL_MS = 60_000;

export function clearManifestMemory(): void {
  manifestMemory = null;
}

export async function getRadarTilesManifest(
  env: Env,
): Promise<RadarTilesManifest | null> {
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
    const obj = await bucket.get(manifestObjectKey());
    if (!obj) return null;
    const text = await obj.text();
    if (!text) return null;
    const manifest = JSON.parse(text) as RadarTilesManifest;
    if (!manifest?.version) return null;
    manifestMemory = { manifest, at: now };
    return manifest;
  } catch {
    return null;
  }
}

/**
 * Load one geohash cell. Prefer stable keys; fall back to versioned paths so
 * hash-diff republishes that only uploaded N changed cells under a new
 * `{version}/` prefix still resolve the unchanged majority.
 */
export async function getRadarCellTile(
  env: Env,
  version: string,
  cell: string,
  fallbackVersions: string[] = [],
): Promise<object | null> {
  const bucket = env.DUMPS;
  if (!bucket) return null;
  const keys = cellKeysForLookup(cell, version, fallbackVersions);
  for (const key of keys) {
    try {
      const obj = await bucket.get(key);
      if (!obj) continue;
      const text = await obj.text();
      if (text) return JSON.parse(text) as object;
    } catch {
      /* try next key */
    }
  }
  return null;
}

export async function putRadarCellTile(
  env: Env,
  version: string,
  cell: string,
  body: unknown,
): Promise<boolean> {
  const bucket = env.DUMPS;
  if (!bucket) return false;
  try {
    await bucket.put(cellObjectKey(cell), JSON.stringify(body), {
      httpMetadata: { contentType: "application/json; charset=utf-8" },
      customMetadata: { dataset_version: version, cell },
    });
    return true;
  } catch {
    return false;
  }
}

export async function putRadarTilesManifest(
  env: Env,
  manifest: RadarTilesManifest,
): Promise<boolean> {
  const bucket = env.DUMPS;
  if (!bucket) return false;
  try {
    const text = JSON.stringify(manifest);
    await bucket.put(manifestObjectKey(), text, {
      httpMetadata: { contentType: "application/json; charset=utf-8" },
    });
    await bucket.put(
      `${R2_PREFIX}/${encodeURIComponent(manifest.version)}/manifest.json`,
      text,
      { httpMetadata: { contentType: "application/json; charset=utf-8" } },
    );
    manifestMemory = { manifest, at: Date.now() };
    return true;
  } catch {
    return false;
  }
}
