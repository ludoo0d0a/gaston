/**
 * Read helpers for wrangler d1 execute --json (ingest scripts).
 */
import { spawnSync } from "node:child_process";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");

export function queryD1(sql, { local = true } = {}) {
  const args = [
    "wrangler",
    "d1",
    "execute",
    "gaston-pois",
    local ? "--local" : "--remote",
    "--json",
    "--command",
    sql,
  ];
  const result = spawnSync("npx", args, {
    cwd: BACKEND_ROOT,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
  if (result.status !== 0) {
    throw new Error(
      `d1 query failed: ${(result.stderr || result.stdout || "").slice(0, 1500)}`,
    );
  }
  const raw = (result.stdout || "").trim();
  if (!raw) return [];
  const parsed = JSON.parse(raw);
  // wrangler may return [{ results: [...] }] or { results: [...] }
  if (Array.isArray(parsed)) {
    return parsed[0]?.results || parsed.results || [];
  }
  return parsed.results || [];
}

function sqlBboxClause(bbox) {
  if (!bbox) return "";
  const nums = [bbox.minLat, bbox.maxLat, bbox.minLon, bbox.maxLon].map(Number);
  if (nums.some((n) => !Number.isFinite(n))) return "";
  const [minLat, maxLat, minLon, maxLon] = nums;
  return ` AND lat BETWEEN ${minLat} AND ${maxLat} AND lon BETWEEN ${minLon} AND ${maxLon}`;
}

function sqlEscapeId(id) {
  return `'${String(id).replace(/'/g, "''")}'`;
}

function sqlIdsClause(ids) {
  const clean = [...new Set((ids || []).map((id) => String(id || "").trim()).filter(Boolean))];
  if (clean.length === 0) return "";
  return ` AND id IN (${clean.map(sqlEscapeId).join(",")})`;
}

/** Load radar zones that may need address enrichment. */
export function loadRadarZonesForGeocode({
  local = true,
  country = "all",
  bbox = null,
  ids = null,
} = {}) {
  let sourceFilter = `source IN ('france-radars','luxembourg-radars','osm')`;
  if (country === "FR") {
    sourceFilter = `source = 'france-radars'`;
  } else if (country === "LU") {
    sourceFilter = `source IN ('luxembourg-radars','osm')`;
  }
  const rows = queryD1(
    `SELECT id, source, kind, lat, lon, radius_m, vma, props_json, updated_at, cell
     FROM zones WHERE ${sourceFilter}${sqlBboxClause(bbox)}${sqlIdsClause(ids)};`,
    { local },
  );
  return rows.map((r) => {
    let props = {};
    try {
      props = JSON.parse(r.props_json || "{}");
    } catch {
      props = {};
    }
    return {
      id: r.id,
      source: r.source,
      kind: r.kind,
      lat: r.lat,
      lon: r.lon,
      radius_m: r.radius_m,
      vma: r.vma,
      props,
      updated_at: r.updated_at,
      cell: r.cell,
    };
  });
}

/** Manual overrides (separate table — never wiped by zone re-import). */
export function loadRadarOverrides({ local = true, ids = null } = {}) {
  const idClause = (() => {
    const clean = [...new Set((ids || []).map((id) => String(id || "").trim()).filter(Boolean))];
    if (clean.length === 0) return "";
    return ` WHERE radar_id IN (${clean.map(sqlEscapeId).join(",")})`;
  })();
  return queryD1(
    `SELECT radar_id, bidirectional, direction, disabled, author, note, updated_at
     FROM radar_overrides${idClause}`,
    { local },
  );
}

/** Canonical Luxembourg PCH rows already in D1 (used when the PCH feed is down). */
export function loadLuRadarZones({ local = true } = {}) {
  const rows = queryD1(
    `SELECT id, source, kind, lat, lon, radius_m, vma, props_json, updated_at, cell
     FROM zones WHERE id LIKE 'lu_radar_%';`,
    { local },
  );
  return rows.map((r) => {
    let props = {};
    try {
      props = JSON.parse(r.props_json || "{}");
    } catch {
      props = {};
    }
    return {
      id: r.id,
      source: r.source,
      kind: r.kind,
      lat: r.lat,
      lon: r.lon,
      radius_m: r.radius_m,
      vma: r.vma,
      props,
      updated_at: r.updated_at,
      cell: r.cell,
    };
  });
}

/** Existing props by id for a source — used to preserve address across seed upserts. */
export function loadZonePropsBySource(source, { local = true } = {}) {
  const rows = queryD1(
    `SELECT id, props_json FROM zones WHERE source = '${String(source).replaceAll("'", "''")}';`,
    { local },
  );
  const map = new Map();
  for (const r of rows) {
    try {
      map.set(r.id, JSON.parse(r.props_json || "{}"));
    } catch {
      map.set(r.id, {});
    }
  }
  return map;
}

function inferCountry(id, props = {}) {
  if (props.country === "FR" || props.country === "LU") return props.country;
  const s = String(id || "");
  if (s.startsWith("fr_") || s.startsWith("france")) return "FR";
  if (s.startsWith("lu_")) return "LU";
  return props.country || null;
}

/**
 * All fixed-radar zones for tile build (FR CSV + LU PCH/OSM).
 * Shape matches scripts/tiles/buildTiles normalizeRadar input.
 */
export function loadRadarZonesForTiles({ local = true } = {}) {
  const rows = queryD1(
    `SELECT id, source, kind, lat, lon, radius_m, vma, props_json, updated_at, cell
     FROM zones
     WHERE source IN ('france-radars','luxembourg-radars','osm');`,
    { local },
  );
  return rows.map((r) => {
    let props = {};
    try {
      props = JSON.parse(r.props_json || "{}");
    } catch {
      props = {};
    }
    const country = inferCountry(r.id, props);
    const addressLabel =
      props.address_label ||
      props.commune ||
      props.city ||
      props.adresse ||
      null;
    return {
      id: r.id,
      lat: r.lat,
      lon: r.lon,
      vma: r.vma,
      kind: r.kind || "speed_control",
      type: props.type || null,
      country,
      source: r.source,
      danger_radius_m: r.radius_m ?? null,
      bidirectional: Boolean(props.bidirectional),
      props: { ...props, country: country || props.country },
      address_label: addressLabel,
      address: props.address && typeof props.address === "object" ? props.address : null,
      category: props.category || null,
      cell: r.cell,
      updated_at: r.updated_at,
    };
  });
}

/** All radar approaches for tile build (geom_json → coordinates). */
export function loadRadarApproachesForTiles({ local = true } = {}) {
  const rows = queryD1(
    `SELECT id, radar_id, provider, provider_feature_id, road_class, name, ref,
            maxspeed, oneway, direction, approach_bearing_deg, distance_m,
            geom_json, dataset_version, attribution, updated_at, provenance_json
     FROM radar_approaches;`,
    { local },
  );
  return rows
    .map((r) => {
      let coordinates = [];
      try {
        const g = JSON.parse(r.geom_json || "[]");
        if (Array.isArray(g)) coordinates = g;
        else if (g?.type === "LineString" && Array.isArray(g.coordinates)) {
          coordinates = g.coordinates;
        }
      } catch {
        return null;
      }
      if (!Array.isArray(coordinates) || coordinates.length < 2) return null;
      let provenance = [];
      try {
        provenance = JSON.parse(r.provenance_json || "[]");
      } catch {
        provenance = [];
      }
      return {
        id: r.id,
        radar_id: r.radar_id,
        provider: r.provider,
        provider_feature_id: r.provider_feature_id,
        road_class: r.road_class,
        name: r.name,
        ref: r.ref,
        maxspeed: r.maxspeed,
        oneway: r.oneway,
        direction: r.direction || "toward_radar",
        approach_bearing_deg: r.approach_bearing_deg,
        distance_m: r.distance_m,
        coordinates,
        dataset_version: r.dataset_version,
        attribution: r.attribution || "© OpenStreetMap",
        updated_at: r.updated_at,
        provenance: Array.isArray(provenance) ? provenance : [],
      };
    })
    .filter(Boolean);
}
