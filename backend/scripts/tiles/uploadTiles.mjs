/**
 * Upload changed radar tiles to R2 (hash diff vs previous manifest).
 * Uses wrangler r2 object put against gaston-dumps (DUMPS binding).
 */
import { spawnSync } from "node:child_process";
import { existsSync, readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  cellObjectKey,
  manifestObjectKey,
  R2_PREFIX,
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
    version,
    previous_version: prev?.version || null,
    tiles_total: (manifest.tiles || []).length,
    tiles_upload: toUpload.length,
    tiles_unchanged: unchanged.length,
    class_a_writes_estimate: toUpload.length + 1, // cells + manifest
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
    const key = cellObjectKey(version, t.cell);
    wranglerPut(key, localPath, { dryRun: false });
    uploaded.push(key);
  }

  const manifestPath = join(outDir, "manifest.json");
  wranglerPut(manifestObjectKey(), manifestPath, { dryRun: false });
  // Also store versioned copy for rollback / debugging.
  wranglerPut(
    `${R2_PREFIX}/${encodeURIComponent(version)}/manifest.json`,
    manifestPath,
    { dryRun: false },
  );
  plan.class_a_writes_estimate = uploaded.length + 2;

  return { plan, uploaded };
}

/** Write a local upload plan JSON (for CI artifacts). */
export function writeUploadPlan(outDir, plan) {
  mkdirSync(outDir, { recursive: true });
  const path = join(outDir, "upload-plan.json");
  writeFileSync(path, JSON.stringify(plan, null, 2), "utf8");
  return path;
}

export function loadJson(path) {
  if (!existsSync(path)) return null;
  return JSON.parse(readFileSync(path, "utf8"));
}
