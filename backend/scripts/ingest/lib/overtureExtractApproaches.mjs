/**
 * Extract upstream road approaches from Overture Maps transportation GeoParquet
 * via DuckDB + bbox filters (no full download).
 *
 * Release default: 2026-12-16.0 (override with OVERTURE_RELEASE env).
 */
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, writeFileSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import {
  ATTRIBUTION,
  PROVIDERS,
  buildApproach,
  defaultUpstreamMeters,
  normalizeRoadClass,
} from "./radarApproachSchema.mjs";
import { minDistToPolylineM, trimTowardRadar, polylineLengthM } from "./geoMath.mjs";
import { matchWaysToRadars } from "./osmExtractApproaches.mjs";

export const DEFAULT_OVERTURE_RELEASE = "2026-12-16.0";

export function overtureSegmentGlob(release = DEFAULT_OVERTURE_RELEASE) {
  return `s3://overturemaps-us-west-2/release/${release}/theme=transportation/type=segment/*`;
}

/**
 * Build a DuckDB SQL script that queries segments intersecting the bbox and
 * writes a JSON array of {id, class, names, speed_limits, subtype, geometry}.
 */
export function buildDuckDbQuery({ release, minLon, minLat, maxLon, maxLat, outJsonPath }) {
  const glob = overtureSegmentGlob(release).replaceAll("'", "''");
  const out = outJsonPath.replaceAll("'", "''");
  return `
INSTALL spatial; LOAD spatial;
INSTALL httpfs; LOAD httpfs;
SET s3_region='us-west-2';
SET s3_access_key_id='';
SET s3_secret_access_key='';
COPY (
  SELECT
    id,
    class,
    subtype,
    names,
    speed_limits,
    ST_AsGeoJSON(geometry) AS geom_json
  FROM read_parquet('${glob}', hive_partitioning=1)
  WHERE bbox.xmin <= ${maxLon}
    AND bbox.xmax >= ${minLon}
    AND bbox.ymin <= ${maxLat}
    AND bbox.ymax >= ${minLat}
    AND subtype = 'road'
) TO '${out}' (FORMAT JSON, ARRAY true);
`.trim();
}

export function waysFromOvertureJson(rows) {
  const ways = [];
  for (const row of rows) {
    let geom;
    try {
      geom = typeof row.geom_json === "string" ? JSON.parse(row.geom_json) : row.geom_json;
    } catch {
      continue;
    }
    if (!geom || geom.type !== "LineString" || !Array.isArray(geom.coordinates)) continue;
    const name =
      row.names?.primary ||
      (Array.isArray(row.names?.common) ? row.names.common[0]?.value : null) ||
      null;
    let maxspeed = null;
    const limits = row.speed_limits;
    if (Array.isArray(limits) && limits[0]?.max_speed?.value != null) {
      maxspeed = Number(limits[0].max_speed.value);
    }
    let oneway = null;
    // Overture uses connectors / access; treat unknown as bidirectional.
    const coords = geom.coordinates;
    const id = String(row.id);
    ways.push({
      id,
      tags: {
        highway: normalizeRoadClass(row.class) || row.class || "unclassified",
        name,
        maxspeed: maxspeed != null ? String(maxspeed) : undefined,
        oneway: oneway == null ? undefined : String(oneway),
        class: row.class,
      },
      coords,
      nds: coords.map((_, i) => `${id}:${i}`),
    });
  }
  return ways;
}

/**
 * Run DuckDB CLI if available; return parsed rows or throw.
 */
export function queryOvertureBboxWithDuckDb({
  release = DEFAULT_OVERTURE_RELEASE,
  minLon,
  minLat,
  maxLon,
  maxLat,
  duckdbBin = "duckdb",
}) {
  const work = join(tmpdir(), `gaston-overture-${Date.now()}`);
  mkdirSync(work, { recursive: true });
  const outJson = join(work, "segments.json");
  const sqlPath = join(work, "query.sql");
  const sql = buildDuckDbQuery({
    release,
    minLon,
    minLat,
    maxLon,
    maxLat,
    outJsonPath: outJson,
  });
  writeFileSync(sqlPath, sql, "utf8");
  const res = spawnSync(duckdbBin, ["-c", `.read ${sqlPath}`], {
    encoding: "utf8",
    maxBuffer: 80 * 1024 * 1024,
    timeout: 600_000,
  });
  if (res.status !== 0) {
    throw new Error(
      `duckdb failed: ${(res.stderr || res.stdout || "").slice(0, 2000)}`,
    );
  }
  if (!existsSync(outJson)) {
    throw new Error("duckdb produced no output JSON");
  }
  const text = readFileSync(outJson, "utf8").trim();
  if (!text) return [];
  return JSON.parse(text);
}

export function extractApproachesFromOvertureRows(rows, radars, { datasetVersion = null } = {}) {
  const ways = waysFromOvertureJson(rows);
  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OVERTURE,
    datasetVersion: datasetVersion || DEFAULT_OVERTURE_RELEASE,
    featureIdOf: (chain) => chain.wayIds[0] || "segment",
  });
}

/** Synthetic Overture-like rows for fixture / offline tests. */
export function sampleOvertureRows() {
  return [
    {
      id: "overture:segment:demo1",
      class: "primary",
      subtype: "road",
      names: { primary: "Avenue Foch" },
      speed_limits: [{ max_speed: { value: 50, unit: "km/h" } }],
      geom_json: JSON.stringify({
        type: "LineString",
        coordinates: [
          [6.18, 48.692],
          [6.182, 48.693],
          [6.184, 48.694],
          [6.186, 48.695],
        ],
      }),
    },
  ];
}

export function extractApproachesForRadars(radars, {
  release = process.env.OVERTURE_RELEASE || DEFAULT_OVERTURE_RELEASE,
  fixture = false,
  duckdbBin = "duckdb",
} = {}) {
  if (fixture) {
    // Sample GeoJSON is centered on Nancy — use a co-located synthetic radar.
    const fixtureRadars = [
      { id: "fr_radar_fixture", lat: 48.694, lon: 6.184 },
    ];
    return extractApproachesFromOvertureRows(sampleOvertureRows(), fixtureRadars, {
      datasetVersion: release,
    });
  }
  if (radars.length === 0) {
    return [];
  }

  let minLat = Infinity;
  let maxLat = -Infinity;
  let minLon = Infinity;
  let maxLon = -Infinity;
  for (const r of radars) {
    minLat = Math.min(minLat, r.lat);
    maxLat = Math.max(maxLat, r.lat);
    minLon = Math.min(minLon, r.lon);
    maxLon = Math.max(maxLon, r.lon);
  }
  // Pad ~1.5 km so approaches have room.
  const pad = 0.02;
  const rows = queryOvertureBboxWithDuckDb({
    release,
    minLon: minLon - pad,
    minLat: minLat - pad,
    maxLon: maxLon + pad,
    maxLat: maxLat + pad,
    duckdbBin,
  });
  return extractApproachesFromOvertureRows(rows, radars, { datasetVersion: release });
}

// Re-export helpers used by tests
export { buildApproach, defaultUpstreamMeters, ATTRIBUTION };
