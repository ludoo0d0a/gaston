/**
 * Luxembourg fixed radars — PCH / data.public.lu (CC0).
 *
 * Dataset: https://data.public.lu/fr/datasets/pch-emplacement-des-radars-fixes/
 * GeoJSON: https://data.geoportail.lu/radar
 * License: Creative Commons Zero (CC0)
 * Update frequency: punctual (last update Nov 2025 on the portal)
 *
 * OSM highway=speed_camera / enforcement=maxspeed is merged as complement
 * (and used as fallback if the PCH feed is unreachable).
 */
import { fetchText } from "../lib/fetch.mjs";
import { saveRawDump } from "../lib/cache.mjs";
import { dedupeRadars } from "../lib/dedupe.mjs";

export const id = "luxembourg-radars";

const GEOJSON_URL = "https://data.geoportail.lu/radar";
const DATASET_PAGE =
  "https://data.public.lu/fr/datasets/pch-emplacement-des-radars-fixes/";
/** Full country bbox for OSM complement / fallback. */
export const LU_BBOX = {
  minLat: 49.44,
  maxLat: 50.19,
  minLon: 5.73,
  maxLon: 6.53,
};

const OVERPASS_ENDPOINTS = [
  "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
  "https://overpass-api.de/api/interpreter",
];

export function zonesFromPchGeoJson(text, { importedAt = new Date().toISOString() } = {}) {
  const root = JSON.parse(text);
  const features = Array.isArray(root.features) ? root.features : [];
  const zones = [];
  features.forEach((feature, idx) => {
    const coords = feature?.geometry?.coordinates;
    if (!Array.isArray(coords) || coords.length < 2) return;
    const lon = Number(coords[0]);
    const lat = Number(coords[1]);
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) return;
    const props = feature.properties || {};
    const rid = String(props.ID ?? props.OBJECTID_1 ?? `lu_${idx}`);
    zones.push({
      id: `lu_radar_${rid}`,
      source: id,
      kind: "speed_control",
      lat,
      lon,
      radius_m: null,
      vma: null,
      updated_at: importedAt,
      props: {
        country: "LU",
        id: rid,
        objectid_1: props.OBJECTID_1 ?? null,
        tranche: props.TRANCON ?? null,
        dir: props.DIR ?? null,
        dir_opposite: props.DIR_ ?? null,
        year: props.YEAR ?? null,
        type: "FIXE",
        aac_zone: true,
        // Keep every native property for the map/admin popup.
        ...Object.fromEntries(
          Object.entries(props).map(([k, v]) => [`pch_${String(k).toLowerCase()}`, v]),
        ),
        provenance: [
          {
            provider: "data.public.lu",
            source: id,
            external_id: rid,
            dataset_version: DATASET_PAGE,
            imported_at: importedAt,
          },
        ],
      },
    });
  });
  return zones;
}

export function zonesFromOsmElements(elements, { importedAt = new Date().toISOString() } = {}) {
  const zones = [];
  for (const el of elements || []) {
    if (el.type !== "node") continue;
    const lat = Number(el.lat);
    const lon = Number(el.lon);
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
    const tags = el.tags || {};
    const isCamera =
      tags.highway === "speed_camera" ||
      tags.enforcement === "maxspeed" ||
      String(tags.enforcement || "").includes("maxspeed");
    if (!isCamera) continue;
    const rid = String(el.id);
    const maxspeed = Number.parseInt(String(tags.maxspeed || ""), 10);
    zones.push({
      id: `osm_node_${rid}`,
      source: "osm",
      kind: "speed_control",
      lat,
      lon,
      radius_m: null,
      vma: Number.isFinite(maxspeed) ? maxspeed : null,
      updated_at: importedAt,
      props: {
        country: "LU",
        type: "FIXE",
        aac_zone: true,
        name: tags.name || null,
        direction: tags.direction || null,
        maxspeed: tags.maxspeed || null,
        highway: tags.highway || null,
        enforcement: tags.enforcement || null,
        provenance: [
          {
            provider: "osm",
            source: "osm",
            external_id: `node/${rid}`,
            dataset_version: "overpass",
            imported_at: importedAt,
          },
        ],
      },
    });
  }
  return zones;
}

async function fetchPchGeoJson() {
  const text = await fetchText(GEOJSON_URL, { label: "luxembourg-radars-pch" });
  saveRawDump(id, "radars.geojson", text);
  return text;
}

async function fetchOsmComplement() {
  const { minLat, maxLat, minLon, maxLon } = LU_BBOX;
  const query = `
[out:json][timeout:90];
(
  node["highway"="speed_camera"](${minLat},${minLon},${maxLat},${maxLon});
  node["enforcement"="maxspeed"](${minLat},${minLon},${maxLat},${maxLon});
);
out body;
`.trim();
  let lastErr;
  for (const endpoint of OVERPASS_ENDPOINTS) {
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
      if (!res.ok) throw new Error(`OSM HTTP ${res.status}: ${body.slice(0, 200)}`);
      saveRawDump(id, "osm-speed-cameras.json", body);
      return JSON.parse(body);
    } catch (err) {
      lastErr = err;
    } finally {
      clearTimeout(t);
    }
  }
  throw lastErr || new Error("OSM Overpass unreachable");
}

export async function ingest() {
  const now = new Date().toISOString();
  let pchZones = [];
  let pchError = null;
  try {
    const text = await fetchPchGeoJson();
    pchZones = zonesFromPchGeoJson(text, { importedAt: now });
  } catch (err) {
    pchError = String(err?.message || err);
    console.log(JSON.stringify({ event: "luxembourg_pch_failed", error: pchError }));
  }

  let osmZones = [];
  let osmError = null;
  try {
    const osm = await fetchOsmComplement();
    osmZones = zonesFromOsmElements(osm.elements || [], { importedAt: now });
  } catch (err) {
    osmError = String(err?.message || err);
    console.log(JSON.stringify({ event: "luxembourg_osm_failed", error: osmError }));
  }

  if (pchZones.length === 0 && osmZones.length === 0) {
    throw new Error(
      `luxembourg-radars: PCH and OSM both failed (pch=${pchError}; osm=${osmError})`,
    );
  }

  const rows = dedupeRadars([...pchZones, ...osmZones]);
  console.log(
    JSON.stringify({
      event: "luxembourg_radars_built",
      pch: pchZones.length,
      osm: osmZones.length,
      deduped: rows.length,
      fallback_osm_only: pchZones.length === 0,
    }),
  );
  return { table: "zones", source: id, rows };
}
