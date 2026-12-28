#!/usr/bin/env node
/**
 * Smart price tile publisher (data-driven; not a blind 30-min brute force).
 *
 * - No publishes 23:00–05:59 Europe/Paris
 * - HEAD Last-Modified probe → skip if ZIP unchanged
 * - Content priceSetHash → skip if prices unchanged
 * - Publish when enough stations moved, or after min interval / max staleness
 *
 * Prices mode NEVER uploads brands.json — only tiles + manifest.
 *
 * Usage:
 *   node scripts/stations/fuel-fr/runFuelTiles.mjs [--upload] [--fixture] [--dry-run] [--force]
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { parseInstantXml } from "./parseInstantXml.mjs";
import { buildFuelTiles } from "./buildFuelTiles.mjs";
import { buildBrandCatalog } from "./buildBrandCatalog.mjs";
import {
  fetchPreviousBrandCatalog,
  fetchPreviousManifest,
  planAndUploadFuelTiles,
} from "./uploadFuelTiles.mjs";
import {
  decidePriceRefresh,
  priceSetHash,
  maxFuelMaj,
} from "./priceRefreshPolicy.mjs";
import {
  headInstantane,
  downloadInstantaneXml,
} from "./probeInstantSource.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const OUT_DIR = join(BACKEND_ROOT, ".cache/fuel-fr/tiles");

function args() {
  const a = process.argv.slice(2);
  return {
    upload: a.includes("--upload"),
    fixture: a.includes("--fixture"),
    dryRun: a.includes("--dry-run") || !a.includes("--upload"),
    force: a.includes("--force"),
  };
}

function exitSkip(decision) {
  console.log(
    JSON.stringify(
      {
        event: "fuel_fr_prices_skipped",
        ...decision,
      },
      null,
      2,
    ),
  );
  process.exit(0);
}

async function main() {
  const opts = args();
  mkdirSync(OUT_DIR, { recursive: true });

  // Fixture path: no live probe / night guard (unit / CI dry-run).
  if (opts.fixture) {
    const xml = readFileSync(join(__dirname, "fixtures/instant-sample.xml"), "utf8");
    const stations = parseInstantXml(xml);
    const brandsPath = join(__dirname, "fixtures/brands-sample.json");
    const brandCatalog = existsSync(brandsPath)
      ? JSON.parse(readFileSync(brandsPath, "utf8"))
      : buildBrandCatalog({ stations });
    const hash = priceSetHash(stations);
    const { manifest } = buildFuelTiles({
      stations,
      brandCatalog,
      outDir: OUT_DIR,
      sourceLastModified: null,
      sourcePriceSetHash: hash,
      sourceMaxMaj: maxFuelMaj(stations),
    });
    const { plan, uploaded } = await planAndUploadFuelTiles({
      outDir: OUT_DIR,
      manifest,
      brandsPath: null,
      uploadBrands: false,
      previousManifest: null,
      upload: false,
      dryRun: true,
    });
    console.log(
      JSON.stringify(
        {
          version: manifest.version,
          stationCount: manifest.stationCount,
          tileCount: manifest.tileCount,
          precision: manifest.precision,
          plan,
          uploaded: uploaded.length,
          fixture: true,
        },
        null,
        2,
      ),
    );
    return;
  }

  let previousManifest = null;
  try {
    previousManifest = await fetchPreviousManifest();
  } catch {
    previousManifest = null;
  }

  // 1) Night guard + HEAD probe (seconds, no ZIP download).
  const head = await headInstantane();
  const headDecision = decidePriceRefresh({
    previousManifest,
    sourceLastModified: head.lastModified,
    force: opts.force,
  });
  if (headDecision.action === "skip") {
    exitSkip(headDecision);
  }

  // 2) Download + content fingerprint.
  const downloaded = await downloadInstantaneXml(OUT_DIR);
  const stations = parseInstantXml(downloaded.xml);
  console.log(`parsed stations=${stations.length}`);

  const contentDecision = decidePriceRefresh({
    previousManifest,
    sourceLastModified: downloaded.lastModified || head.lastModified,
    stations,
    force: opts.force,
  });
  if (contentDecision.action === "skip") {
    exitSkip(contentDecision);
  }

  console.log(
    JSON.stringify({
      event: "fuel_fr_prices_publish",
      reason: contentDecision.reason,
      stationsTouched: contentDecision.stationsTouched,
      sourcePriceSetHash: contentDecision.sourcePriceSetHash,
      sourceMaxMaj: contentDecision.sourceMaxMaj,
      minutesSincePublish: contentDecision.minutesSincePublish,
    }),
  );

  let brandCatalog = null;
  try {
    brandCatalog = await fetchPreviousBrandCatalog();
  } catch (e) {
    console.warn("brand catalog fetch failed:", e.message || e);
  }
  if (!brandCatalog?.stations) {
    brandCatalog = buildBrandCatalog({ stations });
    console.warn(
      `no R2 brands.json — heuristic-only coverage=${brandCatalog.brandCoveragePct}% (not uploaded)`,
    );
  }

  const { manifest } = buildFuelTiles({
    stations,
    brandCatalog,
    outDir: OUT_DIR,
    sourceLastModified: downloaded.lastModified || head.lastModified,
    sourcePriceSetHash: contentDecision.sourcePriceSetHash,
    sourceMaxMaj: contentDecision.sourceMaxMaj,
  });

  writeFileSync(join(OUT_DIR, "brands.local.json"), JSON.stringify(brandCatalog, null, 2));

  const { plan, uploaded } = await planAndUploadFuelTiles({
    outDir: OUT_DIR,
    manifest,
    brandsPath: null,
    uploadBrands: false,
    previousManifest,
    upload: opts.upload,
    dryRun: opts.dryRun,
  });

  if (plan.upload_brands) {
    throw new Error("prices mode must never upload brands.json");
  }

  console.log(
    JSON.stringify(
      {
        version: manifest.version,
        stationCount: manifest.stationCount,
        brandedCount: manifest.brandedCount,
        brandCoveragePct: manifest.brandCoveragePct,
        tileCount: manifest.tileCount,
        precision: manifest.precision,
        sourceLastModified: manifest.sourceLastModified,
        sourcePriceSetHash: manifest.sourcePriceSetHash,
        sourceMaxMaj: manifest.sourceMaxMaj,
        refresh: contentDecision,
        plan,
        uploaded: uploaded.length,
      },
      null,
      2,
    ),
  );
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
