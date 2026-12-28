/**
 * French IRVE station JSON tiles on R2 (DUMPS) — 0 D1 reads on the serve path.
 */
import {
  irveFrCellObjectKey,
  irveFrManifestObjectKey,
} from "./irveFrTileScheme";

export type IrveFrTilesManifest = {
  scheme: string;
  version: string;
  previous_version?: string | null;
  cell_key_scheme?: string | null;
  generated_at: string;
  precision?: number;
  counts: {
    stations: number;
    charge_points: number;
    tiles: number;
  };
  tiles: Array<{
    cell: string;
    precision: number;
    hash: string;
    station_count: number;
    charge_point_count?: number;
    bytes?: number;
  }>;
  split?: Record<string, string[]>;
  github_run_url?: string | null;
};

type MemManifest = { manifest: IrveFrTilesManifest; at: number };
let manifestMemory: MemManifest | null = null;
const MANIFEST_TTL_MS = 60_000;

export function clearIrveFrManifestMemory(): void {
  manifestMemory = null;
}

export async function getIrveFrTilesManifest(
  env: Env,
): Promise<IrveFrTilesManifest | null> {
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
    const obj = await bucket.get(irveFrManifestObjectKey());
    if (!obj) return null;
    const text = await obj.text();
    if (!text) return null;
    const manifest = JSON.parse(text) as IrveFrTilesManifest;
    if (!manifest?.version) return null;
    manifestMemory = { manifest, at: now };
    return manifest;
  } catch {
    return null;
  }
}

export async function getIrveFrCellTile(
  env: Env,
  cell: string,
): Promise<object | null> {
  const bucket = env.DUMPS;
  if (!bucket) return null;
  try {
    const obj = await bucket.get(irveFrCellObjectKey(cell));
    if (!obj) return null;
    const text = await obj.text();
    return text ? (JSON.parse(text) as object) : null;
  } catch {
    return null;
  }
}
