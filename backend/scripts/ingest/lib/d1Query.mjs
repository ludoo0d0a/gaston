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
