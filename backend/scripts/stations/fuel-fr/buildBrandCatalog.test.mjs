import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseInstantXml } from "./parseInstantXml.mjs";
import { buildBrandCatalog } from "./buildBrandCatalog.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const stations = parseInstantXml(
  readFileSync(join(__dirname, "fixtures/instant-sample.xml"), "utf8"),
);
const gasApi = JSON.parse(
  readFileSync(join(__dirname, "fixtures/gas-api-sample.json"), "utf8"),
);
const osm = JSON.parse(
  readFileSync(join(__dirname, "fixtures/osm-fuels-sample.json"), "utf8"),
);

test("buildBrandCatalog prefers OSM ref:FR:prix-carburants over gas-api", () => {
  const catalog = buildBrandCatalog({
    stations,
    gasApiStations: gasApi,
    osmFuels: osm,
  });
  assert.equal(catalog.stations["57280001"].brand, "Auchan");
  assert.equal(catalog.stations["57280001"].brandSource, "osm_ref");
  assert.equal(catalog.stations["57525001"].brand, "Super U");
  assert.ok(catalog.brandCoveragePct >= 50);
});

test("buildBrandCatalog uses gas-api when OSM ref missing", () => {
  const catalog = buildBrandCatalog({ stations, gasApiStations: gasApi, osmFuels: [] });
  assert.equal(catalog.stations["57280001"].brand, "Auchan");
  assert.equal(catalog.stations["57280001"].brandSource, "gas_api");
});

test("buildBrandCatalog falls back to OSM spatial match", () => {
  const spatialOnly = osm.map((o) => ({ ...o, refPrixCarburants: null }));
  const catalog = buildBrandCatalog({
    stations,
    gasApiStations: [],
    osmFuels: spatialOnly,
  });
  assert.equal(catalog.stations["57280001"].brand, "Auchan");
  assert.equal(catalog.stations["57280001"].brandSource, "osm");
});

test("buildBrandCatalog preserves previous brands", () => {
  const catalog = buildBrandCatalog({
    stations,
    previous: {
      "6110002": { brand: "BP", name: "BP Le Cannet", brandSource: "gas_api" },
    },
  });
  assert.equal(catalog.stations["6110002"].brand, "BP");
  assert.ok(
    catalog.stations["6110002"].brandSource === "previous" ||
      catalog.stations["6110002"].brandSource === "gas_api",
  );
});

test("buildBrandCatalog never invents brands", () => {
  const catalog = buildBrandCatalog({
    stations: [
      {
        id: "999",
        lat: 48.8,
        lon: 2.3,
        adresse: "12 rue de la Paix",
        ville: "Paris",
      },
    ],
  });
  assert.equal(catalog.stations["999"], undefined);
  assert.equal(catalog.brandedCount, 0);
});
