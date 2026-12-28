#!/usr/bin/env node
/**
 * Frequent price tile publisher (e.g. every 30 min).
 * Downloads official instant ZIP, joins brand catalog, writes/uploads geohash tiles.
 *
 * Usage:
 *   node scripts/stations/fuel-fr/runFuelTiles.mjs [--upload] [--fixture] [--dry-run]
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";
import { parseInstantXml } from "./parseInstantXml.mjs";
import { buildFuelTiles } from "./buildFuelTiles.mjs";
import { buildBrandCatalog } from "./buildBrandCatalog.mjs";
import {
  fetchPreviousBrandCatalog,
  fetchPreviousManifest,
  planAndUploadFuelTiles,
} from "./uploadFuelTiles.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const OUT_DIR = join(BACKEND_ROOT, ".cache/fuel-fr/tiles");
const INSTANT_URL = "https://donnees.roulez-eco.fr/opendata/instantane";

function args() {
  const a = process.argv.slice(2);
  return {
    upload: a.includes("--upload"),
    fixture: a.includes("--fixture"),
    dryRun: a.includes("--dry-run") || !a.includes("--upload"),
  };
}

async function downloadInstantXml(outDir) {
  const res = await fetch(INSTANT_URL, {
    headers: { "user-agent": "gaston-fuel-fr-tiles/1.0" },
  });
  if (!res.ok) throw new Error(`instantane download failed: ${res.status}`);
  const buf = Buffer.from(await res.arrayBuffer());
  mkdirSync(outDir, { recursive: true });
  const zipPath = join(outDir, "instant.zip");
  writeFileSync(zipPath, buf);
  execFileSync("unzip", ["-o", zipPath, "-d", outDir], { stdio: "pipe" });
  const xmlPath = join(outDir, "PrixCarburants_instantane.xml");
  if (!existsSync(xmlPath)) throw new Error("XML missing after unzip");
  return readFileSync(xmlPath, "latin1");
}

async function main() {
  const opts = args();
  mkdirSync(OUT_DIR, { recursive: true });

  let stations;
  if (opts.fixture) {
    const xml = readFileSync(join(__dirname, "fixtures/instant-sample.xml"), "utf8");
    stations = parseInstantXml(xml);
  } else {
    const xml = await downloadInstantXml(OUT_DIR);
    stations = parseInstantXml(xml);
  }
  console.log(`parsed stations=${stations.length}`);

  let brandCatalog = null;
  if (opts.fixture) {
    const brandsPath = join(__dirname, "fixtures/brands-sample.json");
    brandCatalog = existsSync(brandsPath)
      ? JSON.parse(readFileSync(brandsPath, "utf8"))
      : buildBrandCatalog({
          stations,
          gasApiStations: existsSync(join(__dirname, "fixtures/gas-api-sample.json"))
            ? JSON.parse(readFileSync(join(__dirname, "fixtures/gas-api-sample.json"), "utf8"))
            : [],
          osmFuels: existsSync(join(__dirname, "fixtures/osm-fuels-sample.json"))
            ? JSON.parse(readFileSync(join(__dirname, "fixtures/osm-fuels-sample.json"), "utf8"))
            : [],
        });
  } else {
    try {
      brandCatalog = fetchPreviousBrandCatalog();
    } catch (e) {
      console.warn("brand catalog fetch failed:", e.message || e);
    }
    if (!brandCatalog?.stations) {
      // Lightweight fallback: address heuristics only (no network brand crawl here).
      brandCatalog = buildBrandCatalog({ stations });
      console.warn(
        `no R2 brands.json — heuristic-only coverage=${brandCatalog.brandCoveragePct}%`,
      );
    }
  }

  const { manifest } = buildFuelTiles({
    stations,
    brandCatalog,
    outDir: OUT_DIR,
  });

  const brandsPath = join(OUT_DIR, "brands.json");
  writeFileSync(brandsPath, JSON.stringify(brandCatalog, null, 2));

  let previousManifest = null;
  if (!opts.fixture && opts.upload) {
    try {
      previousManifest = fetchPreviousManifest();
    } catch {
      previousManifest = null;
    }
  }

  const { plan, uploaded } = planAndUploadFuelTiles({
    outDir: OUT_DIR,
    manifest,
    brandsPath: opts.fixture ? null : brandsPath,
    previousManifest,
    upload: opts.upload,
    dryRun: opts.dryRun,
  });

  console.log(
    JSON.stringify(
      {
        version: manifest.version,
        stationCount: manifest.stationCount,
        brandedCount: manifest.brandedCount,
        brandCoveragePct: manifest.brandCoveragePct,
        tileCount: manifest.tileCount,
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
