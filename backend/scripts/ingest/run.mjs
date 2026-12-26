#!/usr/bin/env node
/**
 * Phase 1 ingest CLI — runs outside the Worker (Free CPU limit).
 *
 * Usage:
 *   node scripts/ingest/run.mjs --source=luxembourg-radars --local
 *   node scripts/ingest/run.mjs --source=france-radars --local
 *   node scripts/ingest/run.mjs --source=dotnl --remote
 *   node scripts/ingest/run.mjs --source=dotnl --remote --replace   # DELETE+INSERT (≈2× writes)
 *
 * Free D1 write budget ~100k/day — prefer one large source per run.
 * Limit resets 00:00 UTC; over-limit blocks ALL D1 queries (reads too).
 */
import {
  POI_COLUMNS,
  ZONE_COLUMNS,
  poiSqlCells,
  replaceSourceRows,
  runSql,
  sqlString,
  zoneSqlCells,
} from "./lib/d1.mjs";
import { uploadRawToR2 } from "./lib/cache.mjs";
import {
  mergeOsmFallbackWithExistingLu,
  osmIdsMatchingLuRadars,
  radarsMatch,
} from "./lib/dedupe.mjs";
import { queryD1 } from "./lib/d1Query.mjs";
import { dedupeRadarZones } from "./lib/merge.mjs";
import { readdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = dirname(fileURLToPath(import.meta.url));

/** Soft refuse remote writes above this unless --force (Free = 100k/day). */
const REMOTE_WRITE_SOFT_LIMIT = 90_000;

const SOURCES = {
  gireve: () => import("./sources/gireve.mjs"),
  qualicharge: () => import("./sources/qualicharge.mjs"),
  "france-radars": () => import("./sources/france-radars.mjs"),
  "luxembourg-radars": () => import("./sources/luxembourg-radars.mjs"),
  minetur: () => import("./sources/minetur.mjs"),
  mimit: () => import("./sources/mimit.mjs"),
  "merged-irve": () => import("./sources/merged-irve.mjs"),
  "belgium-nap": () => import("./sources/belgium-nap.mjs"),
  dotnl: () => import("./sources/dotnl.mjs"),
  "fuel-history": () => import("./sources/fuel-history.mjs"),
  "open-toll-data": () => import("./sources/open-toll-data.mjs"),
  "radar-approaches-osm": () => import("./sources/radar-approaches-osm.mjs"),
  "radar-approaches-overture": () =>
    import("./sources/radar-approaches-overture.mjs"),
  "radar-geocode": () => import("./sources/radar-geocode.mjs"),
};

function parseArgs(argv) {
  const out = {
    source: null,
    local: true,
    remote: false,
    help: false,
    replace: false,
    force: false,
  };
  for (const a of argv) {
    if (a === "--help" || a === "-h") out.help = true;
    else if (a === "--remote") {
      out.remote = true;
      out.local = false;
    } else if (a === "--local") out.local = true;
    else if (a === "--replace") out.replace = true;
    else if (a === "--force") out.force = true;
    else if (a.startsWith("--source=")) out.source = a.slice("--source=".length);
  }
  return out;
}

function printHelp() {
  console.log(`Available sources: ${Object.keys(SOURCES).join(", ")}, all
Flags: --source=<id|all> [--local|--remote] [--replace] [--force]
  --replace  DELETE source rows then INSERT (≈2× Free write cost)
  --force    allow remote writes estimated over ${REMOTE_WRITE_SOFT_LIMIT}`);
}

function assertRemoteBudget({ sourceId, rowCount, mode, force }) {
  const estimated = mode === "replace" ? rowCount * 2 : rowCount;
  console.log(
    JSON.stringify({
      event: "write_budget_estimate",
      source: sourceId,
      rows: rowCount,
      mode,
      estimated_row_writes: estimated,
      free_daily_cap: 100_000,
    }),
  );
  if (estimated > REMOTE_WRITE_SOFT_LIMIT && !force) {
    throw new Error(
      `Refusing remote ingest for ${sourceId}: ~${estimated} row writes ` +
        `(Free cap 100k/day). Wait until 00:00 UTC, split sources across days, ` +
        `prefer upsert (default), or pass --force.`,
    );
  }
}

/**
 * Stale OSM-only zones that sit on a kept LU/FR radar (or leftover source=osm).
 * Upserts never delete them by themselves.
 */
function loadStaleOsmRadarIds(keptZones, { local }) {
  let rows = [];
  try {
    rows = queryD1(
      `SELECT id, lat, lon, source, props_json FROM zones
       WHERE id LIKE 'osm_node_%' OR source = 'osm'`,
      { local },
    ).map((row) => {
      let props = {};
      try {
        props = JSON.parse(row.props_json || "{}");
      } catch {
        props = {};
      }
      return { ...row, props };
    });
  } catch (err) {
    console.warn(
      JSON.stringify({
        event: "stale_osm_query_skip",
        error: String(err?.message || err),
      }),
    );
    return [];
  }
  let luRows = [];
  try {
    luRows = queryD1(
      `SELECT id, lat, lon, source, props_json FROM zones WHERE id LIKE 'lu_radar_%'`,
      { local },
    ).map((row) => {
      let props = {};
      try {
        props = JSON.parse(row.props_json || "{}");
      } catch {
        props = {};
      }
      return { ...row, props };
    });
  } catch {
    luRows = [];
  }
  const keptIds = new Set(keptZones.map((z) => z.id));
  const stale = new Set(osmIdsMatchingLuRadars(rows, [...keptZones, ...luRows]));
  for (const row of rows) {
    if (stale.has(row.id)) continue;
    if (keptIds.has(row.id)) continue;
    const near = keptZones.some((z) => radarsMatch(z, row));
    // Always drop pure source=osm leftovers after a Luxembourg seed; also drop
    // osm_node_* that match a kept radar within the match radius.
    if (row.source === "osm" || near) stale.add(row.id);
  }
  return [...stale];
}

function deleteZoneIds(ids, { local }) {
  if (!ids.length) return { zones: 0, approaches: 0 };
  let zones = 0;
  let approaches = 0;
  const chunkSize = 40;
  for (let i = 0; i < ids.length; i += chunkSize) {
    const chunk = ids.slice(i, i + chunkSize);
    const inList = chunk.map((id) => sqlString(id)).join(", ");
    runSql(`DELETE FROM radar_approaches WHERE radar_id IN (${inList});`, local);
    approaches += chunk.length;
    runSql(`DELETE FROM zones WHERE id IN (${inList});`, local);
    zones += chunk.length;
  }
  return { zones, approaches };
}

async function runOne(sourceId, { local, replace, force }) {
  const loader = SOURCES[sourceId];
  if (!loader) throw new Error(`Unknown source: ${sourceId}`);
  const mod = await loader();
  console.log(JSON.stringify({ event: "ingest_start", source: sourceId, local }));
  const result = await mod.ingest();
  const rowCount =
    result.table === "fuel"
      ? (result.national?.length ?? 0) + (result.market?.length ?? 0)
      : result.table === "r2_only"
        ? 0
        : result.rows?.length ?? 0;
  console.log(
    JSON.stringify({
      event: "ingest_parsed",
      source: sourceId,
      table: result.table,
      rows: rowCount,
    }),
  );

  const mode = replace ? "replace" : "upsert";
  if (!local && result.table !== "fuel" && result.table !== "r2_only") {
    assertRemoteBudget({ sourceId, rowCount, mode, force });
  }

  const dumpDir = join(__dirname, "../../.cache/dumps", sourceId);
  try {
    for (const name of readdirSync(dumpDir)) {
      uploadRawToR2(sourceId, name, join(dumpDir, name), { local });
    }
  } catch (e) {
    if (e && e.code !== "ENOENT") {
      console.warn(JSON.stringify({ event: "r2_skip", error: String(e.message || e) }));
    }
  }

  if (result.table === "r2_only") {
    const { uploadCanonicalToll } = await import("./sources/open-toll-data.mjs");
    const uploaded = uploadCanonicalToll(result.mergedPath, { local });
    console.log(
      JSON.stringify({
        event: "ingest_done",
        source: sourceId,
        table: "r2_only",
        files: result.files,
        booths: result.booths,
        ...uploaded,
      }),
    );
    return;
  }

  if (result.table === "fuel") {
    if (!local && !force && rowCount > REMOTE_WRITE_SOFT_LIMIT) {
      assertRemoteBudget({ sourceId, rowCount, mode: "upsert", force });
    }
    const { writeFuelTables } = await import("./sources/fuel-history.mjs");
    const written = writeFuelTables({
      national: result.national,
      market: result.market,
      local,
    });
    console.log(JSON.stringify({ event: "ingest_done", source: sourceId, ...written }));
  } else if (result.table === "pois") {
    const sqlRows = result.rows.map((r) => poiSqlCells(r));
    // Merged JSON is fat; DOT-NL station rows are lean but numerous.
    const batchSize = sourceId.startsWith("merged")
      ? 15
      : sourceId === "dotnl"
        ? 120
        : 40;
    const written = replaceSourceRows({
      table: "pois",
      source: result.source,
      columns: POI_COLUMNS,
      rows: sqlRows,
      local,
      batchSize,
      mode,
    });
    console.log(JSON.stringify({ event: "ingest_done", source: sourceId, ...written }));
  } else if (result.table === "zones") {
    let deduped = dedupeRadarZones(result.rows);
    if (deduped.length !== result.rows.length) {
      console.log(
        JSON.stringify({
          event: "radar_dedupe",
          before: result.rows.length,
          after: deduped.length,
        }),
      );
    }
    if (sourceId === "luxembourg-radars" && result.fallbackOsmOnly) {
      try {
        const { loadLuRadarZones } = await import("./lib/d1Query.mjs");
        const existingLu = loadLuRadarZones({ local });
        const merged = mergeOsmFallbackWithExistingLu(deduped, existingLu);
        if (existingLu.length) {
          console.log(
            JSON.stringify({
              event: "luxembourg_osm_fallback_merged_with_d1",
              existing_lu: existingLu.length,
              incoming: deduped.length,
              after: merged.rows.length,
              drop: merged.dropIds.length,
            }),
          );
          deduped = merged.rows;
          result.dropIds = [
            ...new Set([...(result.dropIds || []), ...merged.dropIds]),
          ];
        }
      } catch (err) {
        console.warn(
          JSON.stringify({
            event: "luxembourg_osm_fallback_merge_skip",
            error: String(err?.message || err),
          }),
        );
      }
    }
    // Preserve reverse-geocoded address across seed upserts (unless --replace).
    if (mode === "upsert") {
      try {
        const { loadZonePropsBySource } = await import("./lib/d1Query.mjs");
        const existing = loadZonePropsBySource(result.source, { local });
        let kept = 0;
        for (const row of deduped) {
          const prev = existing.get(row.id);
          if (prev?.address && !row.props?.address) {
            row.props = { ...(row.props || {}), address: prev.address };
            if (prev.category && !row.props.category) {
              row.props.category = prev.category;
            }
            kept += 1;
          }
        }
        if (kept) {
          console.log(
            JSON.stringify({ event: "preserve_address", kept, source: result.source }),
          );
        }
      } catch (err) {
        console.warn(
          JSON.stringify({
            event: "preserve_address_skip",
            error: String(err?.message || err),
          }),
        );
      }
    }
    const sqlRows = deduped.map((r) => zoneSqlCells(r));
    const written = replaceSourceRows({
      table: "zones",
      source: result.source,
      columns: ZONE_COLUMNS,
      rows: sqlRows,
      local,
      mode,
    });
    // Drop ids collapsed by dedupe (e.g. osm_node_* after merge onto lu_radar_*).
    // Also drop leftover source='osm' rows that re-imports no longer own.
    const dropIds = [
      ...new Set([
        ...(result.dropIds || []),
        ...(sourceId === "luxembourg-radars"
          ? await loadStaleOsmRadarIds(deduped, { local })
          : []),
      ]),
    ];
    if (dropIds.length) {
      const deleted = deleteZoneIds(dropIds, { local });
      console.log(
        JSON.stringify({
          event: "radar_orphan_delete",
          source: sourceId,
          count: dropIds.length,
          ...deleted,
        }),
      );
    }
    console.log(JSON.stringify({ event: "ingest_done", source: sourceId, ...written }));
  } else if (result.table === "radar_geocode") {
    if (typeof mod.writeResult !== "function") {
      throw new Error("radar-geocode missing writeResult()");
    }
    const written = await mod.writeResult(result, { local, replace });
    console.log(JSON.stringify({ event: "ingest_done", source: sourceId, ...written }));
  } else if (result.table === "radar_approaches") {
    // Prefer replace-per-provider so stale geometries are dropped (row counts stay small).
    const approachMode = replace ? "replace" : "replace";
    if (typeof mod.writeResult === "function") {
      const written = await mod.writeResult(result, {
        local,
        replace: approachMode === "replace",
      });
      console.log(JSON.stringify({ event: "ingest_done", source: sourceId, ...written }));
    } else {
      throw new Error(`radar_approaches source ${sourceId} missing writeResult()`);
    }
  } else {
    throw new Error(`Unknown table ${result.table}`);
  }
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help || !args.source) {
    printHelp();
    process.exit(args.help ? 0 : 1);
  }

  const list =
    args.source === "all" ? Object.keys(SOURCES) : [args.source];

  if (args.source === "all") {
    console.warn(
      JSON.stringify({
        event: "write_budget_warning",
        message:
          "Running all sources may exceed D1 Free 100k writes/day. Prefer one source per day.",
      }),
    );
  }

  const { bumpDatasetVersion } = await import("./lib/bumpDatasetVersion.mjs");
  for (const sid of list) {
    await runOne(sid, {
      local: args.local,
      replace: args.replace,
      force: args.force,
    });
    // Invalidate Worker / browser tile caches after radar-affecting sources.
    if (
      /radar|approach|geocode|france-radars|luxembourg-radars/i.test(sid)
    ) {
      bumpDatasetVersion({ local: args.local, reason: sid });
    }
  }
}

main().catch((err) => {
  console.error(JSON.stringify({ event: "ingest_error", error: String(err.stack || err) }));
  process.exit(1);
});
