/**
 * Upload changed IRVE France tiles to R2 (hash diff vs previous manifest).
 * Uses wrangler r2 against gaston-dumps — same secret pattern as radar tiles.
 */
import { spawnSync } from "node:child_process";
import { existsSync, writeFileSync, mkdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  cellObjectKey,
  manifestObjectKey,
  R2_PREFIX,
  CELL_KEY_SCHEME_STABLE,
} from "./tileScheme.mjs";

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
  const prevByCell = new Map((prev?.tiles || []).map((t) => [t.cell, t.hash]));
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
    class_a_writes_estimate: toUpload.length + 1,
    dry_run: Boolean(opts.dryRun) || opts.upload === false,
  };

  if (!opts.upload || opts.dryRun) {
    return { plan, uploaded: [] };
  }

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

  const manifestPath = join(outDir, "manifest.json");
  wranglerPut(manifestObjectKey(), manifestPath, { dryRun: false });
  wranglerPut(
    `${R2_PREFIX}/${encodeURIComponent(version)}/manifest.json`,
    manifestPath,
    { dryRun: false },
  );
  uploaded.push(manifestObjectKey());

  return { plan, uploaded };
}

export function writeUploadPlan(outDir, plan) {
  mkdirSync(outDir, { recursive: true });
  writeFileSync(
    join(outDir, "upload-plan.json"),
    JSON.stringify(plan, null, 2),
    "utf8",
  );
}
