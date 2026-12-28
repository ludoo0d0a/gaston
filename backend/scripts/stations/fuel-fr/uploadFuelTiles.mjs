/**
 * Upload changed fuel-fr tiles + manifest (+ optional brands.json) to R2 gaston-dumps.
 * Reuses existing CLOUDFLARE_RADAR_API_TOKEN / CLOUDFLARE_ACCOUNT_ID via wrangler.
 */
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  BRANDS_OBJECT_KEY,
  MANIFEST_OBJECT_KEY,
  cellObjectKey,
} from "./fuelFrScheme.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const BUCKET = "gaston-dumps";

function wranglerPut(key, localPath, { dryRun = false } = {}) {
  if (dryRun) return { key, dry_run: true };
  const result = spawnSync(
    "npx",
    [
      "wrangler",
      "r2",
      "object",
      "put",
      `${BUCKET}/${key}`,
      "--file",
      localPath,
      "--content-type",
      "application/json; charset=utf-8",
      "--remote",
    ],
    { cwd: BACKEND_ROOT, encoding: "utf8", maxBuffer: 10 * 1024 * 1024 },
  );
  if (result.status !== 0) {
    throw new Error(
      `R2 put failed ${key}: ${(result.stderr || result.stdout || "").slice(0, 800)}`,
    );
  }
  return { key };
}

function wranglerGetJson(key) {
  const tmpDir = join(BACKEND_ROOT, ".cache/fuel-fr");
  mkdirSync(tmpDir, { recursive: true });
  const tmp = join(tmpDir, `get-${key.replace(/\//g, "_")}`);
  const result = spawnSync(
    "npx",
    [
      "wrangler",
      "r2",
      "object",
      "get",
      `${BUCKET}/${key}`,
      "--file",
      tmp,
      "--remote",
    ],
    { cwd: BACKEND_ROOT, encoding: "utf8", maxBuffer: 20 * 1024 * 1024 },
  );
  if (result.status !== 0 || !existsSync(tmp)) return null;
  try {
    return JSON.parse(readFileSync(tmp, "utf8"));
  } catch {
    return null;
  }
}

export function fetchPreviousManifest() {
  return wranglerGetJson(MANIFEST_OBJECT_KEY);
}

export function fetchPreviousBrandCatalog() {
  return wranglerGetJson(BRANDS_OBJECT_KEY);
}

/**
 * @param {{
 *   outDir: string,
 *   manifest: object,
 *   brandsPath?: string|null,
 *   previousManifest?: object|null,
 *   upload?: boolean,
 *   dryRun?: boolean,
 * }} opts
 */
export function planAndUploadFuelTiles(opts) {
  const { outDir, manifest } = opts;
  const prev = opts.previousManifest || null;
  const prevByCell = new Map((prev?.tiles || []).map((t) => [t.cell, t.hash]));
  const toUpload = [];
  const unchanged = [];

  for (const t of manifest.tiles || []) {
    if (prevByCell.get(t.cell) === t.hash) {
      unchanged.push(t.cell);
      continue;
    }
    toUpload.push(t);
  }

  const plan = {
    version: manifest.version,
    previous_version: prev?.version || null,
    tiles_total: (manifest.tiles || []).length,
    tiles_upload: toUpload.length,
    tiles_unchanged: unchanged.length,
    brand_coverage_pct: manifest.brandCoveragePct,
    dry_run: Boolean(opts.dryRun) || opts.upload === false,
  };

  if (!opts.upload || opts.dryRun) {
    return { plan, uploaded: [] };
  }

  const uploaded = [];
  for (const t of toUpload) {
    const local = join(outDir, `${t.cell}.json`);
    if (!existsSync(local)) {
      throw new Error(`Missing tile file ${local}`);
    }
    uploaded.push(wranglerPut(cellObjectKey(t.cell), local));
  }

  const manifestPath = join(outDir, "manifest.json");
  writeFileSync(manifestPath, JSON.stringify(manifest, null, 2));
  uploaded.push(wranglerPut(MANIFEST_OBJECT_KEY, manifestPath));

  if (opts.brandsPath && existsSync(opts.brandsPath)) {
    uploaded.push(wranglerPut(BRANDS_OBJECT_KEY, opts.brandsPath));
  }

  return { plan, uploaded };
}
