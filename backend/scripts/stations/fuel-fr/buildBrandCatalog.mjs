/**
 * Build / refresh the fuel-fr brand catalog for every station_id.
 * Sources (never invent):
 *   1. OSM ref:FR:prix-carburants → official station id
 *   2. gas-api by station id
 *   3. previous catalog
 *   4. OSM spatial match (distance + single brand)
 *   5. address heuristics
 */
import { findBrand, isGenericBrand } from "./brandNormalize.mjs";

const HAVERSINE_R = 6371000;

export function haversineMeters(lat1, lon1, lat2, lon2) {
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return 2 * HAVERSINE_R * Math.asin(Math.sqrt(a));
}

/**
 * @typedef {{ brand: string, name?: string|null, brandSource: string }} BrandEntry
 */

/**
 * @param {{
 *   stations: Array<{id:string, lat:number, lon:number, adresse?:string, ville?:string, address?:string}>,
 *   previous?: Record<string, BrandEntry>|null,
 *   gasApiStations?: Array<{id:string, brand?:string|null, name?:string|null}>|null,
 *   osmFuels?: Array<{lat:number, lon:number, brand?:string|null, name?:string|null, operator?:string|null, refPrixCarburants?: string|null}>|null,
 *   osmMaxMeters?: number,
 *   generatedAt?: string,
 * }} opts
 */
export function buildBrandCatalog(opts) {
  const stations = opts.stations || [];
  const previous = opts.previous || {};
  const gasById = new Map(
    (opts.gasApiStations || [])
      .filter((s) => s?.id)
      .map((s) => [String(s.id), s]),
  );
  const osm = opts.osmFuels || [];
  const osmMax = opts.osmMaxMeters ?? 100;
  const generatedAt = opts.generatedAt || new Date().toISOString();

  /** OSM rows indexed by ref:FR:prix-carburants (official station id). */
  const osmByRef = new Map();
  for (const o of osm) {
    if (!o?.refPrixCarburants) continue;
    const ref = String(o.refPrixCarburants);
    if (!osmByRef.has(ref)) osmByRef.set(ref, o);
  }

  /** @type {Record<string, BrandEntry>} */
  const out = {};
  const sourceCounts = {
    osm_ref: 0,
    gas_api: 0,
    previous: 0,
    osm: 0,
    address_heuristic: 0,
    none: 0,
  };

  for (const st of stations) {
    const id = String(st.id);
    let brand = null;
    let name = null;
    let brandSource = null;

    // 1. OSM official prix-carburants ref (highest confidence spatial join)
    const osmRef = osmByRef.get(id);
    if (osmRef) {
      const resolved = findBrand(
        [osmRef.name, osmRef.operator].filter(Boolean).join(" "),
        osmRef.brand,
      );
      if (resolved && !isGenericBrand(resolved)) {
        brand = resolved;
        name = osmRef.name || resolved;
        brandSource = "osm_ref";
      }
    }

    // 2. Gas API by official station id
    if (!brand) {
      const gas = gasById.get(id);
      if (gas) {
        const resolved = findBrand(gas.name, gas.brand);
        if (resolved && !isGenericBrand(resolved)) {
          brand = resolved;
          name = gas.name || null;
          brandSource = "gas_api";
        }
      }
    }

    // 3. Previous catalog (stable across price refreshes)
    if (!brand) {
      const prev = previous[id];
      if (prev?.brand && !isGenericBrand(prev.brand)) {
        const resolved = findBrand(prev.name, prev.brand) || prev.brand;
        if (resolved && !isGenericBrand(resolved)) {
          brand = resolved;
          name = prev.name || null;
          brandSource = prev.brandSource || "previous";
        }
      }
    }

    // 4. OSM amenity=fuel spatial match (single closest within radius; skip multi-brand parks)
    if (!brand && osm.length) {
      const nearby = [];
      for (const o of osm) {
        if (o.lat == null || o.lon == null) continue;
        const d = haversineMeters(st.lat, st.lon, o.lat, o.lon);
        if (d <= osmMax) {
          const resolved = findBrand(
            [o.name, o.operator].filter(Boolean).join(" "),
            o.brand,
          );
          if (resolved && !isGenericBrand(resolved)) {
            nearby.push({ brand: resolved, name: o.name || resolved, d });
          }
        }
      }
      if (nearby.length) {
        const distinct = new Set(nearby.map((n) => n.brand.toLowerCase()));
        if (distinct.size === 1) {
          const best = nearby.sort((a, b) => a.d - b.d)[0];
          brand = best.brand;
          name = best.name;
          brandSource = "osm";
        }
      }
    }

    // 5. Address / ville heuristics (supermarket & oil majors in text)
    if (!brand) {
      const hay = [st.adresse, st.ville, st.address].filter(Boolean).join(" ");
      const resolved = findBrand(hay, null);
      if (resolved && !isGenericBrand(resolved)) {
        brand = resolved;
        name = resolved;
        brandSource = "address_heuristic";
      }
    }

    if (brand) {
      out[id] = {
        brand,
        name: name || brand,
        brandSource,
      };
      sourceCounts[brandSource] = (sourceCounts[brandSource] || 0) + 1;
    } else {
      sourceCounts.none += 1;
    }
  }

  const stationCount = stations.length;
  const brandedCount = Object.keys(out).length;
  const brandCoveragePct =
    stationCount === 0
      ? 0
      : Math.round((brandedCount / stationCount) * 1000) / 10;

  return {
    version: "v1",
    generatedAt,
    stationCount,
    brandedCount,
    brandCoveragePct,
    sourceCounts,
    stations: out,
  };
}
