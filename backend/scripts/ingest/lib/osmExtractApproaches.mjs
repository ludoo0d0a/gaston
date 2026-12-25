/**
 * Extract upstream road approaches from an OSM PBF/XML near radars.
 *
 * Prefers a regional Geofabrik extract (GHA-friendly). Uses osmium tags-filter
 * when available, else a lightweight XML/JSON path for fixtures.
 *
 * Streaming full France (~5 GB) needs pyosmium on a large runner; default is regional.
 */
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync, unlinkSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import {
  ATTRIBUTION,
  PROVIDERS,
  buildApproach,
  defaultUpstreamMeters,
} from "./radarApproachSchema.mjs";
import { haversineM, minDistToPolylineM, trimTowardRadar, polylineLengthM } from "./geoMath.mjs";

const GEOFABRIK_BASE = "https://download.geofabrik.de";

export function geofabrikUrl(relativePath) {
  return `${GEOFABRIK_BASE}/${relativePath}`;
}

/**
 * Parse a tiny OSM XML fixture (ways + nodes) into approach candidates.
 * Used by unit tests and --fixture mode without downloading PBF.
 */
export function extractApproachesFromOsmXml(xmlText, radars, { datasetVersion = null } = {}) {
  const nodes = new Map();
  const nodeRe = /<node\s+id="(\d+)"[^>]*lat="([^"]+)"[^>]*lon="([^"]+)"/g;
  let m;
  while ((m = nodeRe.exec(xmlText))) {
    nodes.set(m[1], [Number(m[3]), Number(m[2])]); // lon, lat
  }

  const ways = [];
  const wayBlocks = xmlText.split(/<way\s+/).slice(1);
  for (const block of wayBlocks) {
    const idMatch = /^id="(\d+)"/.exec(block);
    if (!idMatch) continue;
    const wayId = idMatch[1];
    const nds = [...block.matchAll(/<nd\s+ref="(\d+)"/g)].map((x) => x[1]);
    const tags = {};
    for (const tm of block.matchAll(/<tag\s+k="([^"]+)"\s+v="([^"]+)"/g)) {
      tags[tm[1]] = tm[2];
    }
    if (!tags.highway) continue;
    const coords = nds.map((id) => nodes.get(id)).filter(Boolean);
    if (coords.length < 2) continue;
    ways.push({ id: wayId, tags, coords });
  }

  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion,
    featureIdOf: (w) => `way/${w.id}`,
  });
}

export function matchWaysToRadars(ways, radars, { provider, datasetVersion, featureIdOf }) {
  const now = new Date().toISOString();
  const out = [];
  const SNAP_M = 80;

  for (const radar of radars) {
    const candidates = [];
    for (const way of ways) {
      const dist = minDistToPolylineM(way.coords, radar.lat, radar.lon);
      if (dist > SNAP_M) continue;
      candidates.push({ way, dist });
    }
    candidates.sort((a, b) => a.dist - b.dist);
    const taken = candidates.slice(0, 3);
    for (const { way } of taken) {
      const roadClass = way.tags.highway || way.tags.class || null;
      const maxM = defaultUpstreamMeters(roadClass);
      const trimmed = trimTowardRadar(way.coords, radar.lat, radar.lon, maxM);
      if (trimmed.length < 2) continue;
      const onewayTag = way.tags.oneway;
      let oneway = null;
      if (onewayTag === "yes" || onewayTag === "1" || onewayTag === "true") oneway = 1;
      else if (onewayTag === "-1") oneway = -1;
      else if (onewayTag === "no" || onewayTag === "0") oneway = 0;

      const maxspeed = parseMaxspeed(way.tags.maxspeed);
      try {
        out.push(
          buildApproach({
            provider,
            radar_id: radar.id,
            provider_feature_id: featureIdOf(way),
            road_class: roadClass,
            name: way.tags.name || way.tags["name:fr"] || null,
            ref: way.tags.ref || null,
            maxspeed,
            oneway,
            direction: "toward_radar",
            distance_m: Math.round(polylineLengthM(trimmed)),
            coordinates: trimmed,
            radar_lat: radar.lat,
            radar_lon: radar.lon,
            dataset_version: datasetVersion,
            attribution: ATTRIBUTION[provider] || ATTRIBUTION.osm,
            updated_at: now,
          }),
        );
      } catch {
        /* skip invalid */
      }
    }
  }
  return out;
}

function parseMaxspeed(raw) {
  if (raw == null || raw === "") return null;
  const s = String(raw).toLowerCase().replace("km/h", "").replace("kmh", "").trim();
  const n = Number.parseInt(s, 10);
  return Number.isFinite(n) ? n : null;
}

/**
 * Convert PBF → filtered GeoJSON LineStrings via osmium (if installed).
 * Falls back to null when osmium is missing (caller uses fixture / skip).
 */
export function pbfToHighwayGeoJson(pbfPath, outPath) {
  const filter = spawnSync(
    "osmium",
    ["tags-filter", pbfPath, "w/highway", "-o", outPath + ".pbf", "--overwrite"],
    { encoding: "utf8", maxBuffer: 20 * 1024 * 1024 },
  );
  if (filter.status !== 0) {
    return { ok: false, error: filter.stderr || filter.stdout || "osmium tags-filter failed" };
  }
  const exportRes = spawnSync(
    "osmium",
    ["export", outPath + ".pbf", "-o", outPath, "--overwrite", "-f", "geojson"],
    { encoding: "utf8", maxBuffer: 50 * 1024 * 1024 },
  );
  if (exportRes.status !== 0) {
    return { ok: false, error: exportRes.stderr || exportRes.stdout || "osmium export failed" };
  }
  return { ok: true };
}

export function waysFromHighwayGeoJson(geojsonText) {
  const fc = JSON.parse(geojsonText);
  const ways = [];
  for (const f of fc.features || []) {
    if (!f.geometry || f.geometry.type !== "LineString") continue;
    const props = f.properties || {};
    const id = String(props.id || props["@id"] || props.osm_id || ways.length);
    ways.push({
      id: id.replace(/^way\//, ""),
      tags: {
        highway: props.highway,
        name: props.name,
        ref: props.ref,
        maxspeed: props.maxspeed,
        oneway: props.oneway,
      },
      coords: f.geometry.coordinates,
    });
  }
  return ways;
}

/**
 * High-level: radars + regional PBF path → approaches.
 * When pbfPath missing, returns [].
 */
export function extractApproachesFromPbf(pbfPath, radars, { datasetVersion = null } = {}) {
  if (!pbfPath || !existsSync(pbfPath)) return [];
  const work = join(tmpdir(), `gaston-osm-${Date.now()}`);
  mkdirSync(work, { recursive: true });
  const geojsonPath = join(work, "highways.geojson");
  const converted = pbfToHighwayGeoJson(pbfPath, geojsonPath);
  if (!converted.ok) {
    throw new Error(converted.error);
  }
  const text = readFileSync(geojsonPath, "utf8");
  const ways = waysFromHighwayGeoJson(text);
  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion: datasetVersion || new Date().toISOString().slice(0, 10),
    featureIdOf: (w) => `way/${w.id}`,
  });
}

/** Built-in micro fixture: one primary road near a Nancy-ish point. */
export function sampleOsmFixtureXml() {
  return `<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6">
  <node id="1" lat="48.692" lon="6.180"/>
  <node id="2" lat="48.693" lon="6.182"/>
  <node id="3" lat="48.694" lon="6.184"/>
  <node id="4" lat="48.695" lon="6.186"/>
  <way id="100">
    <nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="4"/>
    <tag k="highway" v="primary"/>
    <tag k="name" v="Avenue Foch"/>
    <tag k="ref" v="D400"/>
    <tag k="maxspeed" v="50"/>
    <tag k="oneway" v="no"/>
  </way>
</osm>`;
}

export function writeFixtureFile(path) {
  writeFileSync(path, sampleOsmFixtureXml(), "utf8");
  return path;
}

export { haversineM };
