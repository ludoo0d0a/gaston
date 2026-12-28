/**
 * Join instant prices with brand catalog → compact geohash JSON tiles + manifest.
 */
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import {
  FUEL_FR_PRECISION,
  cellObjectKey,
  hashTilePayload,
  partitionStationsByCell,
} from "./fuelFrScheme.mjs";
import { findBrand, isGenericBrand } from "./brandNormalize.mjs";

/**
 * @param {{
 *   stations: object[],
 *   brandCatalog?: { stations?: Record<string, {brand:string, name?:string, brandSource?:string}> }|null,
 *   outDir: string,
 *   version?: string,
 *   generatedAt?: string,
 * }} opts
 */
export function buildFuelTiles(opts) {
  const brandMap = opts.brandCatalog?.stations || {};
  const generatedAt = opts.generatedAt || new Date().toISOString();
  const version =
    opts.version ||
    `fuel-fr-${generatedAt.replace(/[-:TZ.]/g, "").slice(0, 14)}`;

  const enriched = [];
  let brandedCount = 0;

  for (const st of opts.stations || []) {
    const entry = brandMap[String(st.id)];
    let brand = entry?.brand || null;
    let brandSource = entry?.brandSource || null;
    let name = entry?.name || null;

    // Last-chance heuristic on address (same rules as catalog; no invention).
    if (!brand || isGenericBrand(brand)) {
      const hay = [st.adresse, st.ville, st.address].filter(Boolean).join(" ");
      const resolved = findBrand(hay, brand);
      if (resolved && !isGenericBrand(resolved)) {
        brand = resolved;
        brandSource = brandSource || "address_heuristic";
        name = name || resolved;
      } else {
        brand = null;
        brandSource = null;
      }
    }

    if (brand) brandedCount += 1;

    const displayName =
      name ||
      brand ||
      (st.ville ? `Station ${st.ville}` : "Station");

    enriched.push({
      id: String(st.id),
      name: displayName,
      brand: brand || null,
      brandSource: brandSource || null,
      lat: st.lat,
      lon: st.lon,
      address: st.address || "",
      isOnHighway: Boolean(st.isOnHighway),
      open24h: Boolean(st.open24h),
      fuels: st.fuels || [],
      services: st.services || [],
      source: "CloudflareFuelFr",
    });
  }

  const byCell = partitionStationsByCell(enriched, FUEL_FR_PRECISION);
  mkdirSync(opts.outDir, { recursive: true });

  const tilesMeta = [];
  for (const [cell, list] of [...byCell.entries()].sort((a, b) =>
    a[0].localeCompare(b[0]),
  )) {
    const payload = {
      cell,
      precision: FUEL_FR_PRECISION,
      datasetVersion: version,
      generatedAt,
      stations: list.sort((a, b) => a.id.localeCompare(b.id)),
    };
    const hash = hashTilePayload(payload.stations);
    const file = join(opts.outDir, `${cell}.json`);
    writeFileSync(file, JSON.stringify(payload));
    tilesMeta.push({
      cell,
      precision: FUEL_FR_PRECISION,
      hash,
      stationCount: list.length,
      bytes: Buffer.byteLength(JSON.stringify(payload)),
      key: cellObjectKey(cell),
    });
  }

  const stationCount = enriched.length;
  const brandCoveragePct =
    stationCount === 0
      ? 0
      : Math.round((brandedCount / stationCount) * 1000) / 10;

  const manifest = {
    scheme: "geohash",
    dataset: "fuel-fr",
    version,
    generatedAt,
    precision: FUEL_FR_PRECISION,
    stationCount,
    brandedCount,
    brandCoveragePct,
    tileCount: tilesMeta.length,
    brandCatalogGeneratedAt: opts.brandCatalog?.generatedAt || null,
    brandSourceCounts: opts.brandCatalog?.sourceCounts || null,
    // Source freshness (used by price refresh probe / change-threshold rule).
    sourceLastModified: opts.sourceLastModified || null,
    sourcePriceSetHash: opts.sourcePriceSetHash || null,
    sourceMaxMaj: opts.sourceMaxMaj || null,
    tiles: tilesMeta,
  };

  writeFileSync(join(opts.outDir, "manifest.json"), JSON.stringify(manifest, null, 2));
  return { manifest, enriched, tilesMeta };
}
