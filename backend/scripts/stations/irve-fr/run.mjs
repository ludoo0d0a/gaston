#!/usr/bin/env node
/**
 * Build (+ optional R2 upload) French IRVE station tiles from QualiCharge static CSV.
 *
 *   node scripts/stations/irve-fr/run.mjs --fixture
 *   node scripts/stations/irve-fr/run.mjs --from-cache [--upload] [--dry-run]
 *   node scripts/stations/irve-fr/run.mjs --fetch [--upload]
 *
 * Zero D1 writes — publishes only to R2 (gaston-dumps/stations/irve-fr/v1/).
 */
import {
  readFileSync,
  writeFileSync,
  existsSync,
  mkdirSync,
} from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { fetchText } from "../../ingest/lib/fetch.mjs";
import { saveRawDump } from "../../ingest/lib/cache.mjs";
import {
  parseChargePoints,
  aggregateToStations,
} from "./aggregateStations.mjs";
import { buildIrveFrTiles, readManifest } from "./buildTiles.mjs";
import { planAndUploadTiles, writeUploadPlan } from "./uploadTiles.mjs";
import { manifestObjectKey } from "./tileScheme.mjs";
import { r2GetJson } from "../../lib/r2Http.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const DUMP_ROOT = join(BACKEND_ROOT, ".cache/dumps");
const OUT_ROOT = join(BACKEND_ROOT, ".cache/irve-fr-tiles");
const QUALICHARGE_STATIC_URL =
  "https://proxy.transport.data.gouv.fr/resource/qualicharge-irve-statique";

function argFlag(name) {
  return process.argv.includes(`--${name}`);
}

function loadFixtureCsv() {
  return readFileSync(join(__dirname, "fixtures/sample/static.csv"), "utf8");
}

function loadFromCache() {
  const path = join(DUMP_ROOT, "qualicharge", "static.csv");
  if (!existsSync(path)) return null;
  return readFileSync(path, "utf8");
}

async function fetchQualiChargeStatic() {
  const text = await fetchText(QUALICHARGE_STATIC_URL, {
    label: "qualicharge-static-tiles",
  });
  saveRawDump("qualicharge", "static.csv", text);
  return text;
}

async function fetchRemoteManifest() {
  mkdirSync(OUT_ROOT, { recursive: true });
  try {
    const json = await r2GetJson({
      bucket: "gaston-dumps",
      key: manifestObjectKey(),
    });
    if (!json) {
      console.warn(
        JSON.stringify({ event: "irve_fr_prev_manifest_missing" }),
      );
      return null;
    }
    const dest = join(OUT_ROOT, "previous-manifest.json");
    writeFileSync(dest, JSON.stringify(json, null, 2), "utf8");
    return json;
  } catch (e) {
    console.warn(
      JSON.stringify({
        event: "irve_fr_prev_manifest_missing",
        error: String(e?.message || e).slice(0, 400),
      }),
    );
    return null;
  }
}

async function main() {
  const upload = argFlag("upload");
  const dryRun = argFlag("dry-run") || !upload;
  const useFixture = argFlag("fixture");
  const fromCache = argFlag("from-cache");
  const doFetch = argFlag("fetch") || (!useFixture && !fromCache);

  let csvText;
  if (useFixture) {
    csvText = loadFixtureCsv();
  } else if (fromCache) {
    csvText = loadFromCache();
    if (!csvText) {
      console.error(
        JSON.stringify({
          event: "irve_fr_no_cache",
          hint: "Place QualiCharge static.csv under backend/.cache/dumps/qualicharge/ or pass --fetch",
        }),
      );
      process.exit(1);
    }
  } else if (doFetch) {
    csvText = await fetchQualiChargeStatic();
  }

  const chargePoints = parseChargePoints(csvText, "qualicharge");
  if (!chargePoints.length) {
    console.error(JSON.stringify({ event: "irve_fr_no_charge_points" }));
    process.exit(1);
  }

  const stations = aggregateToStations(chargePoints, {
    source: "qualicharge",
  });

  mkdirSync(OUT_ROOT, { recursive: true });
  const prev =
    readManifest(join(OUT_ROOT, "manifest.json")) ||
    (upload && !dryRun ? await fetchRemoteManifest() : null);

  const built = buildIrveFrTiles({
    stations,
    chargePointCount: chargePoints.length,
    outDir: OUT_ROOT,
    previousManifest: prev,
    githubRunUrl: process.env.GITHUB_RUN_URL || null,
  });

  // Compact station dump for local inspection (not uploaded).
  writeFileSync(
    join(OUT_ROOT, "stations.sample.json"),
    JSON.stringify(stations.slice(0, 20), null, 2),
    "utf8",
  );

  const { plan } = await planAndUploadTiles({
    outDir: OUT_ROOT,
    manifest: built.manifest,
    previousManifest: prev,
    upload,
    dryRun,
  });
  writeUploadPlan(OUT_ROOT, plan);

  console.log(
    JSON.stringify({
      event: "irve_fr_tiles_built",
      version: built.version,
      tiles: built.tileCount,
      stations: built.stationCount,
      charge_points: built.chargePointCount,
      upload_plan: plan,
    }),
  );
}

main().catch((err) => {
  console.error(
    JSON.stringify({
      event: "irve_fr_tiles_failed",
      error: String(err?.message || err),
    }),
  );
  process.exit(1);
});
