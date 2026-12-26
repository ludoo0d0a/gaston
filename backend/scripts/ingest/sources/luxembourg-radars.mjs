/**
 * Luxembourg fixed radars — PCH / data.public.lu (CC0).
 *
 * Dataset: https://data.public.lu/fr/datasets/pch-emplacement-des-radars-fixes/
 * GeoJSON: https://data.geoportail.lu/radar
 * License: Creative Commons Zero (CC0)
 * Update frequency: punctual (portal last update Nov 2025)
 *
 * OSM highway=speed_camera / enforcement=maxspeed is merged as complement
 * (and used as fallback if the PCH feed is unreachable). A committed fixture
 * covers CI when both live feeds fail (geoportail SSL / Overpass 406).
 */
import { readFileSync, existsSync } from "node:fs";
import { spawnSync } from "node:child_process";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { saveRawDump } from "../lib/cache.mjs";
import { dedupeRadars, orphanRadarIds } from "../lib/dedupe.mjs";

export const id = "luxembourg-radars";

const __dirname = dirname(fileURLToPath(import.meta.url));
const FIXTURE_OSM = join(
  __dirname,
  "../fixtures/luxembourg-osm-cameras.json",
);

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
  "https://overpass.private.coffee/api/interpreter",
  "https://overpass-api.de/api/interpreter",
];

const UA =
  "Mozilla/5.0 (compatible; gaston-backend-ingest/0.1; +https://github.com/ludoo0d0a/gaston)";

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
    if (el.type && el.type !== "node") continue;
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
            dataset_version: "overpass-or-fixture",
            imported_at: importedAt,
          },
        ],
      },
    });
  }
  return zones;
}

/** curl follows redirects; undici often fails on geoportail SSL from some runners. */
function curlText(url, destLabel) {
  const r = spawnSync(
    "curl",
    [
      "-fsSL",
      "--retry",
      "4",
      "--retry-delay",
      "2",
      "--retry-all-errors",
      "--connect-timeout",
      "40",
      "--max-time",
      "120",
      "-A",
      UA,
      "-H",
      "Accept: application/geo+json, application/json, */*",
      url,
    ],
    { encoding: "utf8", maxBuffer: 20 * 1024 * 1024 },
  );
  if (r.status !== 0) {
    throw new Error(`${destLabel} curl failed: ${(r.stderr || r.stdout || "").slice(0, 200)}`);
  }
  const text = r.stdout || "";
  if (text.length < 20) throw new Error(`${destLabel} empty body`);
  return text;
}

async function fetchPchGeoJson() {
  let lastErr;
  for (let attempt = 1; attempt <= 3; attempt++) {
    try {
      const text = curlText(GEOJSON_URL, "luxembourg-radars-pch");
      saveRawDump(id, "radars.geojson", text);
      return text;
    } catch (err) {
      lastErr = err;
      console.log(
        JSON.stringify({
          event: "luxembourg_pch_retry",
          attempt,
          error: String(err?.message || err).slice(0, 200),
        }),
      );
      if (attempt < 3) {
        spawnSync("sleep", [String(attempt * 4)]);
      }
    }
  }
  throw lastErr;
}

async function fetchOsmOverpass() {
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
          "user-agent": UA,
          accept: "application/json",
          "content-type": "application/x-www-form-urlencoded",
        },
        body: `data=${encodeURIComponent(query)}`,
      });
      const body = await res.text();
      if (!res.ok) throw new Error(`OSM HTTP ${res.status}: ${body.slice(0, 160)}`);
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

function loadOsmFixture() {
  if (!existsSync(FIXTURE_OSM)) {
    throw new Error(`OSM fixture missing: ${FIXTURE_OSM}`);
  }
  const text = readFileSync(FIXTURE_OSM, "utf8");
  saveRawDump(id, "osm-speed-cameras-fixture.json", text);
  return JSON.parse(text);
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
  let osmSource = null;
  try {
    const osm = await fetchOsmOverpass();
    osmZones = zonesFromOsmElements(osm.elements || [], { importedAt: now });
    osmSource = "overpass";
  } catch (err) {
    osmError = String(err?.message || err);
    console.log(JSON.stringify({ event: "luxembourg_osm_failed", error: osmError }));
    try {
      const osm = loadOsmFixture();
      osmZones = zonesFromOsmElements(osm.elements || [], { importedAt: now });
      osmSource = "fixture";
    } catch (fixErr) {
      osmError = `${osmError}; fixture=${fixErr?.message || fixErr}`;
    }
  }

  if (pchZones.length === 0 && osmZones.length === 0) {
    throw new Error(
      `luxembourg-radars: PCH and OSM both failed (pch=${pchError}; osm=${osmError})`,
    );
  }

  const before = [...pchZones, ...osmZones];
  const rows = dedupeRadars(before).map((z) => ({
    ...z,
    // All LU rows land under one source so replace/upsert + orphan deletes stay consistent.
    source: id,
  }));
  const dropIds = orphanRadarIds(before, rows);
  console.log(
    JSON.stringify({
      event: "luxembourg_radars_built",
      pch: pchZones.length,
      osm: osmZones.length,
      osm_source: osmSource,
      deduped: rows.length,
      orphans: dropIds.length,
      fallback_osm_only: pchZones.length === 0,
    }),
  );
  return {
    table: "zones",
    source: id,
    rows,
    dropIds,
    fallbackOsmOnly: pchZones.length === 0,
  };
}
