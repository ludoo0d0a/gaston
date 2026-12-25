import { mkdirSync, writeFileSync, rmSync } from "node:fs";
import { encodeGeohash } from "./geohash.mjs";
import { join } from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { dirname } from "node:path";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const CACHE_SQL = join(BACKEND_ROOT, ".cache/sql");

export function sqlString(value) {
  if (value == null) return "NULL";
  return `'${String(value).replaceAll("'", "''")}'`;
}

export function sqlNum(value) {
  if (value == null || !Number.isFinite(Number(value))) return "NULL";
  return String(Number(value));
}

/**
 * Upsert or full-replace rows for a source in `pois` or `zones`.
 *
 * Free D1 bills every deleted/inserted/updated row. Full DELETE+INSERT ≈ 2× rows
 * and will blow the 100k/day Free cap on large sources (e.g. DOT-NL).
 * Default `mode: "upsert"` only writes the new/updated rows.
 */
export function replaceSourceRows({
  table,
  source,
  columns,
  rows,
  local = true,
  batchSize = 40,
  mode = "upsert",
  sourceColumn = "source",
}) {
  if (table !== "pois" && table !== "zones" && table !== "radar_approaches") {
    throw new Error(`unsupported table ${table}`);
  }
  mkdirSync(CACHE_SQL, { recursive: true });
  const stamp = Date.now();
  const files = [];
  let deleteWrites = 0;

  if (mode === "replace") {
    const deleteSql = `DELETE FROM ${table} WHERE ${sourceColumn} = ${sqlString(source)};`;
    const deleteFile = join(CACHE_SQL, `${source}_delete_${stamp}.sql`);
    writeFileSync(deleteFile, deleteSql, "utf8");
    files.push(deleteFile);
    runWranglerSqlFile(deleteFile, local);
    deleteWrites = 1;
  }

  const conflictUpdate = columns
    .filter((c) => c !== "id")
    .map((c) => `${c} = excluded.${c}`)
    .join(", ");

  let written = 0;
  for (let i = 0; i < rows.length; i += batchSize) {
    const chunk = rows.slice(i, i + batchSize);
    const values = chunk
      .map((row) => `(${columns.map((c) => row[c]).join(", ")})`)
      .join(",\n");
    const sql =
      mode === "replace"
        ? `INSERT INTO ${table} (${columns.join(", ")}) VALUES\n${values};`
        : `INSERT INTO ${table} (${columns.join(", ")}) VALUES\n${values}\nON CONFLICT(id) DO UPDATE SET ${conflictUpdate};`;
    const file = join(CACHE_SQL, `${source}_ins_${stamp}_${i}.sql`);
    writeFileSync(file, sql, "utf8");
    files.push(file);
    runWranglerSqlFile(file, local);
    written += chunk.length;
  }

  const metaSql = `
INSERT INTO ingest_meta (source, last_success_at, etag_or_version, row_count, write_count)
VALUES (${sqlString(source)}, ${sqlString(new Date().toISOString())}, NULL, ${written}, ${written + deleteWrites})
ON CONFLICT(source) DO UPDATE SET
  last_success_at = excluded.last_success_at,
  row_count = excluded.row_count,
  write_count = excluded.write_count;
`.trim();
  const metaFile = join(CACHE_SQL, `${source}_meta_${stamp}.sql`);
  writeFileSync(metaFile, metaSql, "utf8");
  files.push(metaFile);
  runWranglerSqlFile(metaFile, local);

  for (const f of files) {
    try {
      rmSync(f);
    } catch {
      /* ignore */
    }
  }

  return { written, deleteWrites, mode };
}

export function runSql(sql, local) {
  const file = join(CACHE_SQL, `adhoc_${Date.now()}_${Math.random().toString(16).slice(2)}.sql`);
  mkdirSync(CACHE_SQL, { recursive: true });
  writeFileSync(file, sql, "utf8");
  try {
    runWranglerSqlFile(file, local);
  } finally {
    try {
      rmSync(file);
    } catch {
      /* ignore */
    }
  }
}

function runWranglerSqlFile(file, local) {
  const args = [
    "wrangler",
    "d1",
    "execute",
    "gaston-pois",
    local ? "--local" : "--remote",
    "--file",
    file,
    "--yes",
  ];
  let lastErr = "";
  for (let attempt = 1; attempt <= 6; attempt++) {
    const result = spawnSync("npx", args, {
      cwd: BACKEND_ROOT,
      encoding: "utf8",
      maxBuffer: 20 * 1024 * 1024,
    });
    if (result.status === 0) return;
    lastErr = (result.stderr || result.stdout || "").slice(0, 2000);
    const busy = /long-running import|Cannot start another import/i.test(lastErr);
    if (!busy || attempt === 6) break;
    const waitMs = attempt * 15000;
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, waitMs);
  }
  throw new Error(`wrangler d1 execute failed (${file}): ${lastErr}`);
}

/** Build SQL-ready cell map for a pois row. */
export function poiSqlCells(poi) {
  return {
    id: sqlString(poi.id),
    source: sqlString(poi.source),
    category: sqlString(poi.category),
    lat: sqlNum(poi.lat),
    lon: sqlNum(poi.lon),
    name: sqlString(poi.name),
    station_id: sqlString(poi.station_id),
    props_json: sqlString(JSON.stringify(poi.props ?? {})),
    etat: sqlString(poi.etat),
    occupation: sqlString(poi.occupation),
    updated_at: sqlString(poi.updated_at),
    dynamic_updated_at: sqlString(poi.dynamic_updated_at),
  };
}

export const POI_COLUMNS = [
  "id",
  "source",
  "category",
  "lat",
  "lon",
  "name",
  "station_id",
  "props_json",
  "etat",
  "occupation",
  "updated_at",
  "dynamic_updated_at",
];

export function zoneSqlCells(zone) {
  return {
    id: sqlString(zone.id),
    source: sqlString(zone.source),
    kind: sqlString(zone.kind),
    lat: sqlNum(zone.lat),
    lon: sqlNum(zone.lon),
    radius_m: sqlNum(zone.radius_m),
    vma: sqlNum(zone.vma),
    props_json: sqlString(JSON.stringify(zone.props ?? {})),
    updated_at: sqlString(zone.updated_at),
    cell:
      Number.isFinite(Number(zone.lat)) && Number.isFinite(Number(zone.lon))
        ? sqlString(encodeGeohash(Number(zone.lat), Number(zone.lon), 5))
        : "NULL",
  };
}

export const ZONE_COLUMNS = [
  "id",
  "source",
  "kind",
  "lat",
  "lon",
  "radius_m",
  "vma",
  "props_json",
  "updated_at",
  "cell",
];

export function approachSqlCells(row) {
  return {
    id: sqlString(row.id),
    radar_id: sqlString(row.radar_id),
    provider: sqlString(row.provider),
    provider_feature_id: sqlString(row.provider_feature_id),
    road_class: sqlString(row.road_class),
    name: sqlString(row.name),
    ref: sqlString(row.ref),
    maxspeed: sqlNum(row.maxspeed),
    oneway: sqlNum(row.oneway),
    direction: sqlString(row.direction),
    approach_bearing_deg: sqlNum(row.approach_bearing_deg),
    distance_m: sqlNum(row.distance_m),
    geom_json: sqlString(row.geom_json),
    cell: sqlString(row.cell),
    radar_lat: sqlNum(row.radar_lat),
    radar_lon: sqlNum(row.radar_lon),
    dataset_version: sqlString(row.dataset_version),
    attribution: sqlString(row.attribution),
    updated_at: sqlString(row.updated_at),
    provenance_json: sqlString(row.provenance_json || "[]"),
  };
}

export const APPROACH_SQL_COLUMNS = [
  "id",
  "radar_id",
  "provider",
  "provider_feature_id",
  "road_class",
  "name",
  "ref",
  "maxspeed",
  "oneway",
  "direction",
  "approach_bearing_deg",
  "distance_m",
  "geom_json",
  "cell",
  "radar_lat",
  "radar_lon",
  "dataset_version",
  "attribution",
  "updated_at",
  "provenance_json",
];
