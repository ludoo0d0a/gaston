/**
 * Upload changed IRVE France tiles to R2 (hash diff vs previous manifest).
 * Uses direct Cloudflare R2 HTTP API with bounded parallel PUTs (not wrangler-per-tile).
 * Same secrets as radar/fuel-fr: CLOUDFLARE_RADAR_API_TOKEN + CLOUDFLARE_ACCOUNT_ID.
 */
import { existsSync, writeFileSync, mkdirSync, readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  cellObjectKey,
  manifestObjectKey,
  R2_PREFIX,
  CELL_KEY_SCHEME_STABLE,
} from "./tileScheme.mjs";
import {
  r2PutFiles,
  r2PutObject,
  DEFAULT_R2_CONCURRENCY,
} from "../../lib/r2Http.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BUCKET = "gaston-dumps";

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
 *   concurrency?: number,
 *   fetchImpl?: typeof fetch,
 * }} opts
 */
export async function planAndUploadTiles(opts) {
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
    concurrency: opts.concurrency ?? DEFAULT_R2_CONCURRENCY,
    class_a_writes_estimate: toUpload.length + 2,
    dry_run: Boolean(opts.dryRun) || opts.upload === false,
  };

  if (!opts.upload || opts.dryRun) {
    return { plan, uploaded: [] };
  }

  const items = [];
  for (const t of toUpload) {
    const localPath = join(outDir, "cells", `${t.cell}.json`);
    if (!existsSync(localPath)) {
      throw new Error(`missing tile file ${localPath}`);
    }
    items.push({ key: cellObjectKey(t.cell), localPath });
  }

  const uploadedKeys = await r2PutFiles({
    bucket: BUCKET,
    items,
    concurrency: opts.concurrency ?? DEFAULT_R2_CONCURRENCY,
    fetchImpl: opts.fetchImpl,
    onProgress: (p) => {
      if (p.done === p.total || p.done % 100 === 0) {
        console.log(`irve-fr r2 upload ${p.done}/${p.total}`);
      }
    },
  });

  const manifestPath = join(outDir, "manifest.json");
  const manifestBody = readFileSync(manifestPath);
  await r2PutObject({
    bucket: BUCKET,
    key: manifestObjectKey(),
    body: manifestBody,
    fetchImpl: opts.fetchImpl,
  });
  await r2PutObject({
    bucket: BUCKET,
    key: `${R2_PREFIX}/${encodeURIComponent(version)}/manifest.json`,
    body: manifestBody,
    fetchImpl: opts.fetchImpl,
  });

  const uploaded = uploadedKeys.map((u) => u.key);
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
