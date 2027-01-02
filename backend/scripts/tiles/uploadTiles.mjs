/**
 * Upload changed radar tiles to R2 (hash diff vs previous manifest).
 * Cells use **stable** keys (`radar-tiles/v2/cells/{cell}.json`) so a version
 * bump never orphans unchanged tiles. Uses wrangler r2 against gaston-dumps.
 */
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  cellObjectKey,
  cellObjectKeyVersioned,
  manifestObjectKey,
  R2_PREFIX,
  CELL_KEY_SCHEME_STABLE,
} from "./tileScheme.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../..");
const BUCKET = "gaston-dumps";

function wranglerPut(key, localPath, { dryRun = false } = {}) {
  if (dryRun) {
    return { key, dry_run: true };
  }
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

/**
 * Previous publishes used versioned cell keys. When migrating to stable keys,
 * every cell must be uploaded once even if its content hash is unchanged.
 */
export function needsStableKeyMigration(previousManifest) {
  if (!previousManifest) return true;
  return previousManifest.cell_key_scheme !== CELL_KEY_SCHEME_STABLE;
}

/**
 * @param {{
 *   outDir: string,
 *   manifest: object,
 *   previousManifest?: object | null,
 *   dryRun?: boolean,
 *   upload?: boolean,
 * }} opts
 */
export function planAndUploadTiles(opts) {
  const { outDir, manifest } = opts;
  const prev = opts.previousManifest || null;
  const prevByCell = new Map(
    (prev?.tiles || []).map((t) => [t.cell, t.hash]),
  );
  const version = manifest.version;
  const migrateStable = needsStableKeyMigration(prev);
  const toUpload = [];
  const unchanged = [];

  for (const t of manifest.tiles || []) {
    if (!migrateStable && prevByCell.get(t.cell) === t.hash) {
      unchanged.push(t.cell);
      continue;
    }
    toUpload.push(t);
  }

  const plan = {
    version,
    previous_version: prev?.version || null,
    cell_key_scheme: CELL_KEY_SCHEME_STABLE,
    stable_key_migration: migrateStable,
    tiles_total: (manifest.tiles || []).length,
    tiles_upload: toUpload.length,
    tiles_unchanged: unchanged.length,
    class_a_writes_estimate: toUpload.length + 1, // cells + manifest
    // Contract: cells always before manifest.json (atomic publish for clients).
    manifest_after_cells: true,
    dry_run: Boolean(opts.dryRun) || opts.upload === false,
  };

  if (!opts.upload || opts.dryRun) {
    return { plan, uploaded: [] };
  }

  // Atomic publish: upload **all** cell objects first, then the manifest.
  // Never put manifest.json before cells finish — a mid-run crash must leave
  // the previous manifest pointing at still-reachable tiles (GAS-39).
  const uploaded = [];
  for (const t of toUpload) {
    const localPath = join(outDir, "cells", `${t.cell}.json`);
    if (!existsSync(localPath)) {
      throw new Error(`missing tile file ${localPath}`);
    }
    const key = cellObjectKey(t.cell);
    wranglerPut(key, localPath, { dryRun: false });
    uploaded.push(key);
  }

  if (toUpload.length > 0 && uploaded.length !== toUpload.length) {
    throw new Error(
      `refusing manifest publish: uploaded ${uploaded.length}/${toUpload.length} cells`,
    );
  }

  const manifestPath = join(outDir, "manifest.json");
  wranglerPut(manifestObjectKey(), manifestPath, { dryRun: false });
  // Versioned manifest copy for rollback / debugging.
  wranglerPut(
    `${R2_PREFIX}/${encodeURIComponent(version)}/manifest.json`,
    manifestPath,
    { dryRun: false },
  );
  plan.class_a_writes_estimate = uploaded.length + 2;

  return { plan, uploaded };
}

/**
 * Copy versioned R2 cells → stable keys (no local rebuild).
 * Tries each fallback version until the object is found.
 *
 * @param {{
 *   manifest: object,
 *   versions: string[],
 *   dryRun?: boolean,
 *   limit?: number,
 * }} opts
 */
export function migrateVersionedCellsToStable(opts) {
  const versions = (opts.versions || []).filter(Boolean);
  const dryRun = Boolean(opts.dryRun);
  const limit = opts.limit ?? Infinity;
  const tiles = opts.manifest?.tiles || [];
  const migrated = [];
  const missing = [];
  let checked = 0;

  for (const t of tiles) {
    if (checked >= limit) break;
    checked += 1;
    const cell = t.cell;
    const stable = cellObjectKey(cell);
    let found = false;
    for (const v of versions) {
      const legacy = cellObjectKeyVersioned(v, cell);
      if (dryRun) {
        migrated.push({ cell, from: legacy, to: stable, dry_run: true });
        found = true;
        break;
      }
      const tmp = join(BACKEND_ROOT, ".cache", "radar-tiles", "migrate", `${cell}.json`);
      mkdirSync(dirname(tmp), { recursive: true });
      const get = spawnSync(
        "npx",
        [
          "wrangler",
          "r2",
          "object",
          "get",
          `${BUCKET}/${legacy}`,
          "--file",
          tmp,
          "--remote",
        ],
        { cwd: BACKEND_ROOT, encoding: "utf8", maxBuffer: 10 * 1024 * 1024 },
      );
      if (get.status !== 0) continue;
      wranglerPut(stable, tmp, { dryRun: false });
      migrated.push({ cell, from: legacy, to: stable });
      found = true;
      break;
    }
    if (!found) missing.push(cell);
  }

  return {
    checked,
    migrated: migrated.length,
    missing: missing.length,
    missing_cells: missing.slice(0, 20),
    dry_run: dryRun,
  };
}

/** Write a local upload plan JSON (for CI artifacts). */
export function writeUploadPlan(outDir, plan) {
  mkdirSync(outDir, { recursive: true });
  const path = join(outDir, "upload-plan.json");
  writeFileSync(path, JSON.stringify(plan, null, 2), "utf8");
  return path;
}

export function loadJson(path) {
  return JSON.parse(readFileSync(path, "utf8"));
}
