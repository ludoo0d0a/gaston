#!/usr/bin/env node
/**
 * Daily/weekly brand catalog refresh → R2 stations/fuel-fr/v1/brands.json
 *
 * Usage:
 *   node scripts/stations/fuel-fr/runBrandCatalog.mjs [--upload] [--fixture] [--skip-osm] [--skip-gas-api]
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync } from "node:child_process";
import { parseInstantXml } from "./parseInstantXml.mjs";
import { buildBrandCatalog } from "./buildBrandCatalog.mjs";
import { fetchOsmFuels } from "./fetchOsmFuels.mjs";
import { fetchGasApiBrands } from "./fetchGasApiBrands.mjs";
import { fetchPreviousBrandCatalog } from "./uploadFuelTiles.mjs";
import { BRANDS_OBJECT_KEY } from "./fuelFrScheme.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const OUT_DIR = join(BACKEND_ROOT, ".cache/fuel-fr/brands");
const INSTANT_URL = "https://donnees.roulez-eco.fr/opendata/instantane";

function args() {
  const a = process.argv.slice(2);
  return {
    upload: a.includes("--upload"),
    fixture: a.includes("--fixture"),
    skipOsm: a.includes("--skip-osm"),
    skipGasApi: a.includes("--skip-gas-api"),
  };
}

async function downloadInstantXml() {
  const res = await fetch(INSTANT_URL, {
    headers: { "user-agent": "gaston-fuel-fr-brand-catalog/1.0" },
  });
  if (!res.ok) throw new Error(`instantane download failed: ${res.status}`);
  const buf = Buffer.from(await res.arrayBuffer());
  const zipPath = join(OUT_DIR, "instant.zip");
  mkdirSync(OUT_DIR, { recursive: true });
  writeFileSync(zipPath, buf);
  // Prefer system unzip for ISO-8859-1 XML inside zip
  execFileSync("unzip", ["-o", zipPath, "-d", OUT_DIR], { stdio: "pipe" });
  const xmlName = "PrixCarburants_instantane.xml";
  const xmlPath = join(OUT_DIR, xmlName);
  if (!existsSync(xmlPath)) {
    throw new Error("XML missing after unzip");
  }
  return readFileSync(xmlPath, "latin1");
}

function loadFixtureStations() {
  const path = join(__dirname, "fixtures/instant-sample.xml");
  return parseInstantXml(readFileSync(path, "utf8"));
}

async function main() {
  const opts = args();
  mkdirSync(OUT_DIR, { recursive: true });

  let stations;
  if (opts.fixture) {
    stations = loadFixtureStations();
  } else {
    const xml = await downloadInstantXml();
    stations = parseInstantXml(xml);
  }
  console.log(`stations=${stations.length}`);

  let previous = null;
  if (!opts.fixture) {
    try {
      previous = fetchPreviousBrandCatalog();
    } catch (e) {
      console.warn("previous brands fetch skipped:", e.message || e);
    }
  } else if (existsSync(join(__dirname, "fixtures/brands-sample.json"))) {
    previous = JSON.parse(
      readFileSync(join(__dirname, "fixtures/brands-sample.json"), "utf8"),
    );
  }

  let gasApiStations = [];
  if (!opts.skipGasApi && !opts.fixture) {
    console.log("fetching gas-api brands…");
    gasApiStations = await fetchGasApiBrands({
      onProgress: (p) => {
        if (p.blocked) console.warn("gas-api blocked by challenge — continuing");
        else if (p.index % 20 === 0) console.log("gas-api", p);
      },
    });
    console.log(`gas-api branded ids=${gasApiStations.length}`);
  } else if (opts.fixture && existsSync(join(__dirname, "fixtures/gas-api-sample.json"))) {
    gasApiStations = JSON.parse(
      readFileSync(join(__dirname, "fixtures/gas-api-sample.json"), "utf8"),
    );
  }

  let osmFuels = [];
  if (!opts.skipOsm && !opts.fixture) {
    console.log("fetching OSM fuel brands…");
    osmFuels = await fetchOsmFuels({
      onProgress: (p) => console.log("osm", p),
    });
    console.log(`osm fuels=${osmFuels.length}`);
  } else if (opts.fixture && existsSync(join(__dirname, "fixtures/osm-fuels-sample.json"))) {
    osmFuels = JSON.parse(
      readFileSync(join(__dirname, "fixtures/osm-fuels-sample.json"), "utf8"),
    );
  }

  const catalog = buildBrandCatalog({
    stations,
    previous: previous?.stations || null,
    gasApiStations,
    osmFuels,
  });

  const brandsPath = join(OUT_DIR, "brands.json");
  writeFileSync(brandsPath, JSON.stringify(catalog, null, 2));
  console.log(
    JSON.stringify(
      {
        brandedCount: catalog.brandedCount,
        stationCount: catalog.stationCount,
        brandCoveragePct: catalog.brandCoveragePct,
        sourceCounts: catalog.sourceCounts,
        uploaded: false,
      },
      null,
      2,
    ),
  );

  if (opts.upload) {
    // Reuse upload helper: put brands.json only (empty tile plan)
    const { spawnSync } = await import("node:child_process");
    const result = spawnSync(
      "npx",
      [
        "wrangler",
        "r2",
        "object",
        "put",
        `gaston-dumps/${BRANDS_OBJECT_KEY}`,
        "--file",
        brandsPath,
        "--content-type",
        "application/json; charset=utf-8",
        "--remote",
      ],
      { cwd: BACKEND_ROOT, encoding: "utf8", maxBuffer: 10 * 1024 * 1024 },
    );
    if (result.status !== 0) {
      throw new Error(
        `R2 brands upload failed: ${(result.stderr || result.stdout || "").slice(0, 800)}`,
      );
    }
    console.log(`uploaded ${BRANDS_OBJECT_KEY}`);
  }
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
