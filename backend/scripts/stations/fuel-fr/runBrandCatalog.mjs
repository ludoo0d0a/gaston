#!/usr/bin/env node
/**
 * Daily/weekly brand catalog refresh → R2 stations/fuel-fr/v1/brands.json
 *
 * OSM brands from Geofabrik / openstreetmap.fr PBF + osmium (no public Overpass).
 * gas-api.ovh is best-effort with tight timeouts + circuit breaker.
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
import {
  fetchPreviousBrandCatalog,
  uploadBrandCatalog,
} from "./uploadFuelTiles.mjs";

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
    signal: AbortSignal.timeout(120_000),
  });
  if (!res.ok) throw new Error(`instantane download failed: ${res.status}`);
  const buf = Buffer.from(await res.arrayBuffer());
  const zipPath = join(OUT_DIR, "instant.zip");
  mkdirSync(OUT_DIR, { recursive: true });
  writeFileSync(zipPath, buf);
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
  const started = Date.now();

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
      previous = await fetchPreviousBrandCatalog();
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
    console.log("fetching gas-api brands (timeout + circuit breaker)…");
    gasApiStations = await fetchGasApiBrands({
      onProgress: (p) => {
        if (p.circuit_open || p.blocked) {
          console.warn("gas-api circuit open — continuing without full crawl", p);
        } else if (p.index != null && p.index % 25 === 0) {
          console.log("gas-api", p);
        }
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
    console.log("fetching OSM fuel brands via osmium (no Overpass)…");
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
  const elapsedMs = Date.now() - started;
  console.log(
    JSON.stringify(
      {
        brandedCount: catalog.brandedCount,
        stationCount: catalog.stationCount,
        brandCoveragePct: catalog.brandCoveragePct,
        sourceCounts: catalog.sourceCounts,
        elapsedMs,
        uploaded: false,
      },
      null,
      2,
    ),
  );

  if (opts.upload) {
    await uploadBrandCatalog(brandsPath);
    console.log(`uploaded stations/fuel-fr/v1/brands.json in ${elapsedMs}ms wall so far`);
  }
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
