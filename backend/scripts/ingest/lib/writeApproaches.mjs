/**
 * Persist standardized radar approaches to NDJSON (R2 dump) + D1.
 */
import { mkdirSync, writeFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  APPROACH_SQL_COLUMNS,
  approachSqlCells,
  replaceSourceRows,
  runSql,
  sqlString,
} from "./d1.mjs";
import { approachToSqlRow } from "./radarApproachSchema.mjs";
import { dedupeApproaches } from "./dedupe.mjs";
import { uploadRawToR2, saveRawDump } from "./cache.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");

export function writeApproachesNdjson(approaches, { provider, label = "approaches" }) {
  const dumpId = `radar-approaches-${provider}`;
  const lines = approaches.map((a) => JSON.stringify(a)).join("\n") + (approaches.length ? "\n" : "");
  const fileName = `${label}.ndjson`;
  saveRawDump(dumpId, fileName, lines);
  const abs = join(BACKEND_ROOT, ".cache/dumps", dumpId, fileName);
  return { dumpId, fileName, abs, bytes: Buffer.byteLength(lines, "utf8") };
}

export function persistApproaches(approaches, {
  provider,
  local = true,
  replace = true,
  uploadR2 = true,
}) {
  const deduped = dedupeApproaches(approaches);
  const nd = writeApproachesNdjson(deduped, { provider });
  if (uploadR2) {
    try {
      uploadRawToR2(nd.dumpId, nd.fileName, nd.abs, { local });
    } catch (e) {
      console.warn(JSON.stringify({ event: "r2_skip", error: String(e.message || e) }));
    }
  }

  const radarIds = [...new Set(deduped.map((a) => a.radar_id).filter(Boolean))];
  if (replace && radarIds.length) {
    // Drop previous legs for these radars (including the old wrong-direction ids)
    // then upsert the canonical rows. Other regions are left untouched.
    const inList = radarIds.map((id) => sqlString(id)).join(", ");
    runSql(
      `DELETE FROM radar_approaches WHERE radar_id IN (${inList});`,
      local,
    );
  }

  const sqlRows = deduped.map((a) => approachSqlCells(approachToSqlRow(a)));
  const written = replaceSourceRows({
    table: "radar_approaches",
    source: provider,
    sourceColumn: "provider",
    columns: APPROACH_SQL_COLUMNS,
    rows: sqlRows,
    local,
    batchSize: 25,
    mode: "upsert",
  });

  return {
    provider,
    rows: deduped.length,
    ndjson_bytes: nd.bytes,
    ...written,
  };
}

/** Estimate storage: geom + metadata. */
export function estimateStorageBytes(approaches) {
  return approaches.reduce((sum, a) => sum + Buffer.byteLength(JSON.stringify(a), "utf8"), 0);
}
