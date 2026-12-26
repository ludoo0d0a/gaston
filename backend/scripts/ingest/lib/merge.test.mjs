import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  MERGE_VERSION,
  haversineMeters,
  isSamePoi,
  mergePois,
} from "./merge.mjs";

/** Maizières / Talange fixtures — mirrors shared MaizieresBrandMergeTest. */
const LIDL_TALANGE_LAT = 49.2372;
const LIDL_TALANGE_LON = 6.1751;

describe("MERGE_VERSION", () => {
  it("is aligned with shared PoiMergeVersion.CURRENT (≥2)", () => {
    assert.ok(MERGE_VERSION >= 2);
  });
});

describe("FR dual fuel feed merge (Etalab + GasAPI)", () => {
  it("merges Lidl Talange when both have prices and brands differ (Route vs Lidl)", () => {
    const etalab = {
      id: "57525003",
      source: "DataGouvPrixCarburant",
      category: "gas",
      lat: LIDL_TALANGE_LAT,
      lon: LIDL_TALANGE_LON,
      name: "Station TALANGE",
      address: "RUE DE LA GARE, 57525, TALANGE",
      props: { brand: "Route", prices: { Gazole: 1.65 }, address: "RUE DE LA GARE, 57525, TALANGE" },
    };
    const gasApi = {
      id: "a1b2c3d4-lidl-talange-0001",
      source: "GasAPI",
      category: "gas",
      lat: LIDL_TALANGE_LAT + 0.0008,
      lon: LIDL_TALANGE_LON,
      name: "Lidl",
      address: "Rue de la Gare, 57525 Talange",
      props: { brand: "Lidl", prices: { Gazole: 1.649 }, address: "Rue de la Gare, 57525 Talange" },
    };
    const dist = haversineMeters(etalab.lat, etalab.lon, gasApi.lat, gasApi.lon);
    assert.ok(dist > 50 && dist < 250, `expected ~90m, got ${dist}`);
    assert.equal(isSamePoi(etalab, gasApi), true);
    const merged = mergePois([etalab, gasApi]);
    assert.equal(merged.length, 1);
  });

  it("merges coarse Semécourt DataGouv with accurate GasAPI via address", () => {
    const coarse = {
      id: "57280001",
      source: "DataGouvPrixCarburant",
      category: "gas",
      lat: 49.199,
      lon: 6.15,
      name: "Station SEMéCOURT",
      address: "VOIE ROMAINE, 57280, SEMéCOURT",
      props: {
        brand: null,
        prices: { Gazole: 1.7 },
        address: "VOIE ROMAINE, 57280, SEMéCOURT",
        postcode: "57280",
      },
    };
    const accurate = {
      id: "gasapi-semecourt-uuid",
      source: "GasAPI",
      category: "gas",
      lat: 49.1947746,
      lon: 6.1464533,
      name: "Auchan",
      address: "Voie Romaine, 57280 Semécourt",
      props: {
        brand: "Auchan",
        prices: { Gazole: 1.699 },
        address: "Voie Romaine, 57280 Semécourt",
        postcode: "57280",
      },
    };
    const dist = haversineMeters(coarse.lat, coarse.lon, accurate.lat, accurate.lon);
    assert.ok(dist > 250 && dist < 800, `expected ~500m coarse drift, got ${dist}`);
    assert.equal(isSamePoi(coarse, accurate), true);
  });

  it("keeps Lidl and Total separate within 300m", () => {
    const lidl = {
      id: "lidl",
      source: "GasAPI",
      category: "gas",
      lat: 49.212,
      lon: 6.162,
      name: "Lidl",
      props: { brand: "Lidl", prices: { Gazole: 1.6 } },
    };
    const total = {
      id: "total",
      source: "GasAPI",
      category: "gas",
      lat: 49.212 + 0.0015,
      lon: 6.162,
      name: "Total Access",
      props: { brand: "Total", prices: { Gazole: 1.72 } },
    };
    assert.equal(isSamePoi(lidl, total), false);
    assert.equal(mergePois([lidl, total]).length, 2);
  });
});
