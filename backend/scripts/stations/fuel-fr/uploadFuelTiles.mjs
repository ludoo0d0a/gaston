/**
 * Upload changed fuel-fr tiles + manifest to R2 gaston-dumps.
 * Uses direct Cloudflare R2 HTTP API with bounded parallel PUTs (not wrangler-per-tile).
 * Reuses CLOUDFLARE_RADAR_API_TOKEN / CLOUDFLARE_ACCOUNT_ID — no new secrets.
 *
 * NOTE: brands.json is intentionally NOT uploaded from prices mode.
 * Only runBrandCatalog.mjs (via uploadBrandCatalog / uploadBrands:true) may publish it.
 */
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  BRANDS_OBJECT_KEY,
  MANIFEST_OBJECT_KEY,
  cellObjectKey,
} from "./fuelFrScheme.mjs";
import {
  r2GetJson,
  r2PutFiles,
  r2PutObject,
  DEFAULT_R2_CONCURRENCY,
} from "../../lib/r2Http.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BUCKET = "gaston-dumps";

export async function fetchPreviousManifest() {
  return r2GetJson({ bucket: BUCKET, key: MANIFEST_OBJECT_KEY });
}

export async function fetchPreviousBrandCatalog() {
  return r2GetJson({ bucket: BUCKET, key: BRANDS_OBJECT_KEY });
}

/**
 * @param {{
 *   outDir: string,
 *   manifest: object,
 *   brandsPath?: string|null,
 *   previousManifest?: object|null,
 *   upload?: boolean,
 *   dryRun?: boolean,
 *   concurrency?: number,
 *   fetchImpl?: typeof fetch,
 *   accountId?: string,
 *   token?: string,
 *   uploadBrands?: boolean,
 * }} opts
 */
export async function planAndUploadFuelTiles(opts) {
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
    concurrency: opts.concurrency ?? DEFAULT_R2_CONCURRENCY,
    upload_brands: Boolean(opts.uploadBrands && opts.brandsPath),
    dry_run: Boolean(opts.dryRun) || opts.upload === false,
  };

  if (!opts.upload || opts.dryRun) {
    return { plan, uploaded: [] };
  }

  const items = [];
  for (const t of toUpload) {
    const local = join(outDir, `${t.cell}.json`);
    if (!existsSync(local)) {
      throw new Error(`Missing tile file ${local}`);
    }
    items.push({ key: cellObjectKey(t.cell), localPath: local });
  }

  const creds = {
    fetchImpl: opts.fetchImpl,
    accountId: opts.accountId,
    token: opts.token,
  };

  const uploaded = await r2PutFiles({
    bucket: BUCKET,
    items,
    concurrency: opts.concurrency ?? DEFAULT_R2_CONCURRENCY,
    ...creds,
    onProgress: (p) => {
      if (p.done === p.total || p.done % 50 === 0) {
        console.log(`r2 upload ${p.done}/${p.total}`);
      }
    },
  });

  const manifestPath = join(outDir, "manifest.json");
  writeFileSync(manifestPath, JSON.stringify(manifest, null, 2));
  await r2PutObject({
    bucket: BUCKET,
    key: MANIFEST_OBJECT_KEY,
    body: readFileSync(manifestPath),
    ...creds,
  });
  uploaded.push({ key: MANIFEST_OBJECT_KEY });

  if (opts.uploadBrands && opts.brandsPath && existsSync(opts.brandsPath)) {
    await r2PutObject({
      bucket: BUCKET,
      key: BRANDS_OBJECT_KEY,
      body: readFileSync(opts.brandsPath),
      ...creds,
    });
    uploaded.push({ key: BRANDS_OBJECT_KEY });
  }

  return { plan, uploaded };
}

/** Upload a single brands.json (brand catalog path only). */
export async function uploadBrandCatalog(brandsPath, { fetchImpl } = {}) {
  if (!existsSync(brandsPath)) {
    throw new Error(`brands.json missing at ${brandsPath}`);
  }
  await r2PutObject({
    bucket: BUCKET,
    key: BRANDS_OBJECT_KEY,
    body: readFileSync(brandsPath),
    fetchImpl,
  });
  return { key: BRANDS_OBJECT_KEY };
}
