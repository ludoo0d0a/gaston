/**
 * Load fixed radars for approach extraction (France CSV + Luxembourg PCH/OSM).
 */
import { fetchJson, fetchText } from "./fetch.mjs";
import { saveRawDump } from "./cache.mjs";
import { dedupeRadars } from "./dedupe.mjs";
import { loadRadarOverrides, loadRadarZonesForGeocode } from "./d1Query.mjs";
import { applyRadarOverrides } from "./radarOverrides.mjs";
import {
  zonesFromPchGeoJson,
  zonesFromOsmElements,
  LU_BBOX,
} from "../sources/luxembourg-radars.mjs";

const DATASET_API =
  "https://www.data.gouv.fr/api/1/datasets/liste-des-radars-fixes-en-france/";
const FALLBACK_CSV =
  "https://static.data.gouv.fr/resources/liste-des-radars-fixes-en-france/20251230-134204/jeu-de-donnees-liste-des-radars-fixes-en-france-12-2025.csv";
const LU_GEOJSON_URL = "https://data.geoportail.lu/radar";

/** Build a Geofabrik FR région entry (nested …/name/name-latest.osm.pbf). */
function frRegion(name, minLat, maxLat, minLon, maxLon) {
  return {
    minLat,
    maxLat,
    minLon,
    maxLon,
    geofabrik: `europe/france/${name}/${name}-latest.osm.pbf`,
    country: "FR",
  };
}

/**
 * Geofabrik regional extracts — each fits GitHub-hosted runners.
 * Prefer matrix over `france` meta-region rather than the ~5.1 GB national PBF.
 * Bboxes are padded / overlapped so border radars are not dropped between regions
 * (notably the former Lorraine south / Franche-Comte north gap ~48.1-48.25).
 * Overseas DOM: Guadeloupe, Martinique, Guyane, Reunion (Mayotte has 0 fixed radars).
 */
export const REGIONS = {
  alsace: frRegion("alsace", 47.25, 49.25, 6.7, 8.35),
  aquitaine: frRegion("aquitaine", 42.7, 45.8, -1.9, 1.3),
  auvergne: frRegion("auvergne", 44.5, 46.9, 1.9, 4.6),
  "basse-normandie": frRegion("basse-normandie", 48.2, 49.85, -2.1, 0.6),
  bourgogne: frRegion("bourgogne", 46.0, 48.5, 2.7, 5.6),
  bretagne: frRegion("bretagne", 47.15, 48.95, -5.25, -0.95),
  centre: frRegion("centre", 46.2, 49.0, -0.1, 3.3),
  "champagne-ardenne": frRegion("champagne-ardenne", 47.7, 50.2, 3.2, 6.0),
  corse: frRegion("corse", 41.25, 43.1, 8.4, 9.7),
  "franche-comte": frRegion("franche-comte", 46.1, 48.4, 5.2, 7.3),
  guadeloupe: frRegion("guadeloupe", 15.8, 16.55, -61.85, -60.95),
  guyane: frRegion("guyane", 2.05, 5.85, -54.65, -51.55),
  "haute-normandie": frRegion("haute-normandie", 48.6, 50.15, -0.05, 2.0),
  "ile-de-france": frRegion("ile-de-france", 48.05, 49.3, 1.3, 3.7),
  "languedoc-roussillon": frRegion("languedoc-roussillon", 42.25, 45.2, 1.6, 5.0),
  limousin: frRegion("limousin", 44.8, 46.6, 0.5, 2.7),
  lorraine: frRegion("lorraine", 47.95, 49.7, 4.9, 7.35),
  martinique: frRegion("martinique", 14.35, 14.9, -61.25, -60.8),
  "midi-pyrenees": frRegion("midi-pyrenees", 42.2, 45.2, -0.4, 4.1),
  "nord-pas-de-calais": frRegion("nord-pas-de-calais", 49.9, 51.15, 1.4, 4.4),
  "pays-de-la-loire": frRegion("pays-de-la-loire", 46.1, 48.7, -2.7, 1.1),
  picardie: frRegion("picardie", 48.7, 50.5, 1.3, 4.4),
  "poitou-charentes": frRegion("poitou-charentes", 44.9, 47.3, -1.8, 1.3),
  "provence-alpes-cote-d-azur": frRegion(
    "provence-alpes-cote-d-azur",
    42.8,
    45.2,
    4.1,
    7.9,
  ),
  reunion: frRegion("reunion", -21.45, -20.8, 55.15, 55.9),
  "rhone-alpes": frRegion("rhone-alpes", 44.0, 46.6, 3.7, 7.3),
  luxembourg: {
    ...LU_BBOX,
    geofabrik: "europe/luxembourg/luxembourg-latest.osm.pbf",
    country: "LU",
    /** Pad Overpass highway fetch past the Geofabrik LU cut so BE/DE border roads snap. */
    overpassPadDeg: 0.06,
  },
};

/** All French Geofabrik région keys (excludes Luxembourg). */
export const FRANCE_REGION_KEYS = Object.keys(REGIONS).filter(
  (k) => REGIONS[k].country === "FR",
);

async function resolveCsvUrl() {
  try {
    const root = await fetchJson(DATASET_API, { label: "france-radars-dataset" });
    const resources = Array.isArray(root.resources) ? root.resources : [];
    const csvs = resources.filter((r) => {
      const format = String(r.format || "").toLowerCase();
      const mime = String(r.mime || "").toLowerCase();
      return format === "csv" || mime.includes("csv");
    });
    csvs.sort((a, b) =>
      String(b.last_modified || b.created_at || "").localeCompare(
        String(a.last_modified || a.created_at || ""),
      ),
    );
    if (csvs[0]?.url) return csvs[0].url;
  } catch {
    /* fallback */
  }
  return FALLBACK_CSV;
}

export async function loadFranceRadars({ bbox = null, limit = null, dumpId = "radar-approaches" } = {}) {
  const url = await resolveCsvUrl();
  const csvText = await fetchText(url, { label: "france-radars-csv" });
  saveRawDump(dumpId, "radars.csv", csvText);

  const lines = csvText
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);
  if (lines.length === 0) return [];

  let idIdx = 0;
  let typeIdx = 1;
  let vmaIdx = 3;
  let latIdx = 4;
  let lonIdx = 5;
  const header = lines[0].split(";").map((h) => h.trim().toLowerCase());
  header.forEach((colName, idx) => {
    if (colName.includes("numéro") || colName.includes("numero") || colName === "id")
      idIdx = idx;
    else if (colName.includes("type")) typeIdx = idx;
    else if (colName.includes("vma") || colName.includes("vitesse")) vmaIdx = idx;
    else if (colName.includes("lat")) latIdx = idx;
    else if (colName.includes("long") || colName.includes("lon")) lonIdx = idx;
  });

  const radars = [];
  for (let i = 1; i < lines.length; i++) {
    const parts = lines[i].split(";").map((p) => p.trim());
    if (parts.length <= Math.max(latIdx, lonIdx)) continue;
    const rid = parts[idIdx];
    if (!rid) continue;
    const lat = Number(String(parts[latIdx] || "").replace("+", "").replace(",", "."));
    const lon = Number(String(parts[lonIdx] || "").replace("+", "").replace(",", "."));
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
    if (bbox) {
      if (lat < bbox.minLat || lat > bbox.maxLat || lon < bbox.minLon || lon > bbox.maxLon) {
        continue;
      }
    }
    const vmaRaw = parts[vmaIdx] || "NA";
    const vma = Number.parseInt(vmaRaw, 10);
    radars.push({
      id: `fr_radar_${rid}`,
      lat,
      lon,
      vma: Number.isFinite(vma) ? vma : null,
      type: parts[typeIdx] || "FIXE",
      country: "FR",
    });
    if (limit != null && radars.length >= limit) break;
  }
  return radars;
}

function inBbox(lat, lon, bbox) {
  if (!bbox) return true;
  return (
    lat >= bbox.minLat &&
    lat <= bbox.maxLat &&
    lon >= bbox.minLon &&
    lon <= bbox.maxLon
  );
}

async function fetchLuOsmNodes() {
  const { minLat, maxLat, minLon, maxLon } = LU_BBOX;
  const query = `
[out:json][timeout:90];
(
  node["highway"="speed_camera"](${minLat},${minLon},${maxLat},${maxLon});
  node["enforcement"="maxspeed"](${minLat},${minLon},${maxLat},${maxLon});
);
out body;
`.trim();
  const endpoint = "https://maps.mail.ru/osm/tools/overpass/api/interpreter";
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), 100_000);
  try {
    const res = await fetch(endpoint, {
      method: "POST",
      signal: ctrl.signal,
      headers: {
        "user-agent":
          "Mozilla/5.0 (compatible; gaston-backend-ingest/0.1; +https://github.com/geoking)",
        "content-type": "application/x-www-form-urlencoded",
      },
      body: `data=${encodeURIComponent(query)}`,
    });
    const body = await res.text();
    if (!res.ok) throw new Error(`OSM HTTP ${res.status}`);
    return JSON.parse(body);
  } finally {
    clearTimeout(t);
  }
}

/** PCH GeoJSON with OSM speed_camera complement / fallback. */
export async function loadLuxembourgRadars({
  bbox = null,
  limit = null,
  dumpId = "radar-approaches",
} = {}) {
  let zones = [];
  try {
    const text = await fetchText(LU_GEOJSON_URL, { label: "luxembourg-radars-pch" });
    saveRawDump(dumpId, "luxembourg-radars.geojson", text);
    zones = zonesFromPchGeoJson(text);
  } catch (err) {
    console.log(
      JSON.stringify({
        event: "load_luxembourg_pch_failed",
        error: String(err?.message || err),
      }),
    );
  }
  try {
    const osm = await fetchLuOsmNodes();
    saveRawDump(dumpId, "luxembourg-osm-cameras.json", JSON.stringify(osm));
    zones = dedupeRadars([
      ...zones,
      ...zonesFromOsmElements(osm.elements || []),
    ]);
  } catch (err) {
    console.log(
      JSON.stringify({
        event: "load_luxembourg_osm_failed",
        error: String(err?.message || err),
      }),
    );
    try {
      const { readFileSync } = await import("node:fs");
      const { join, dirname } = await import("node:path");
      const { fileURLToPath } = await import("node:url");
      const fixture = join(
        dirname(fileURLToPath(import.meta.url)),
        "../fixtures/luxembourg-osm-cameras.json",
      );
      const osm = JSON.parse(readFileSync(fixture, "utf8"));
      zones = dedupeRadars([
        ...zones,
        ...zonesFromOsmElements(osm.elements || []),
      ]);
    } catch (fixErr) {
      console.log(
        JSON.stringify({
          event: "load_luxembourg_fixture_failed",
          error: String(fixErr?.message || fixErr),
        }),
      );
    }
  }
  const radars = [];
  for (const z of zones) {
    if (!inBbox(z.lat, z.lon, bbox)) continue;
    radars.push({
      id: z.id,
      lat: z.lat,
      lon: z.lon,
      vma: z.vma,
      type: z.props?.type || "FIXE",
      country: z.props?.country || "LU",
      bidirectional: Boolean(z.props?.dir && z.props?.dir_opposite),
      direction: z.props?.direction || z.props?.dir || null,
    });
    if (limit != null && radars.length >= limit) break;
  }
  return radars;
}

function radarFromZone(z) {
  const props = z.props || {};
  return {
    id: z.id,
    lat: z.lat,
    lon: z.lon,
    vma: z.vma,
    type: props.type || props.type_de_radar || "FIXE",
    country: props.country || null,
    bidirectional:
      props.bidirectional === true ||
      Boolean(props.dir && props.dir_opposite),
    direction: props.direction || props.dir || null,
  };
}

function parseRadarIds(ids) {
  if (ids == null) return null;
  if (Array.isArray(ids)) {
    const clean = [...new Set(ids.map((id) => String(id || "").trim()).filter(Boolean))];
    return clean.length ? clean : null;
  }
  const clean = [
    ...new Set(
      String(ids)
        .split(/[\s,]+/)
        .map((id) => id.trim())
        .filter(Boolean),
    ),
  ];
  return clean.length ? clean : null;
}

function filterByIds(radars, ids) {
  if (!ids) return radars;
  const want = new Set(ids);
  return radars.filter((r) => want.has(r.id));
}

/** Prefer seeded D1 zones (stable ids + addresses) when the table is populated. */
export function loadRadarsFromD1({
  bbox = null,
  limit = null,
  local = false,
  ids = null,
} = {}) {
  const idList = parseRadarIds(ids);
  try {
    // When targeting specific ids, skip bbox/country scans (1–N primary-key reads).
    const zones = loadRadarZonesForGeocode({
      local,
      country: "all",
      bbox: idList ? null : bbox,
      ids: idList,
    });
    let overrides = [];
    try {
      overrides = loadRadarOverrides({ local, ids: idList });
    } catch (err) {
      console.log(
        JSON.stringify({
          event: "load_radar_overrides_skip",
          error: String(err?.message || err),
        }),
      );
    }
    const out = [];
    for (const z of zones) {
      if (!idList && bbox && !inBbox(z.lat, z.lon, bbox)) continue;
      out.push(radarFromZone(z));
    }
    const withOverrides = applyRadarOverrides(out, overrides);
    if (limit != null && Number.isFinite(limit)) {
      return withOverrides.slice(0, limit);
    }
    return withOverrides;
  } catch (err) {
    console.log(
      JSON.stringify({
        event: "load_radars_d1_failed",
        error: String(err?.message || err),
      }),
    );
    return [];
  }
}

/**
 * Radars for approach extraction in a named region.
 * Uses D1 zones when present so PCH/Overpass outages cannot drop seeded radars.
 * Falls back to live France CSV + Luxembourg PCH/OSM.
 */
export async function loadRadarsForRegion({
  bbox,
  limit = null,
  dumpId = "radar-approaches",
  includeLuxembourg = true,
  local = false,
  ids = null,
} = {}) {
  const idList = parseRadarIds(ids);
  const fromD1 = loadRadarsFromD1({ bbox, limit: null, local, ids: idList });
  if (fromD1.length > 0) {
    console.log(
      JSON.stringify({
        event: "radars_from_d1",
        count: fromD1.length,
        local,
        ids: idList || undefined,
      }),
    );
    if (limit != null && Number.isFinite(limit)) return fromD1.slice(0, limit);
    return fromD1;
  }

  const fr = filterByIds(await loadFranceRadars({ bbox, limit: null, dumpId }), idList);
  let lu = [];
  if (includeLuxembourg) {
    const overlapsLu =
      !bbox ||
      (bbox.maxLat >= LU_BBOX.minLat &&
        bbox.minLat <= LU_BBOX.maxLat &&
        bbox.maxLon >= LU_BBOX.minLon &&
        bbox.minLon <= LU_BBOX.maxLon);
    if (overlapsLu) {
      lu = filterByIds(
        await loadLuxembourgRadars({ bbox, limit: null, dumpId }),
        idList,
      );
    }
  }
  // Dedupe FR↔LU↔OSM-shaped zone objects then map back to approach radar shape.
  const asZones = [...fr, ...lu].map((r) => ({
    id: r.id,
    source: String(r.id).startsWith("lu_") || String(r.id).startsWith("osm_node_")
      ? "luxembourg-radars"
      : "france-radars",
    kind: "speed_control",
    lat: r.lat,
    lon: r.lon,
    vma: r.vma,
    updated_at: new Date().toISOString(),
    props: {
      country: r.country,
      type: r.type,
      bidirectional: r.bidirectional === true,
      direction: r.direction || null,
    },
  }));
  const merged = dedupeRadars(asZones);
  const out = merged.map((z) => radarFromZone(z));
  if (limit != null && Number.isFinite(limit)) return out.slice(0, limit);
  return out;
}
