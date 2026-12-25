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
} from "./d1.mjs";
import { approachToSqlRow } from "./radarApproachSchema.mjs";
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
  const nd = writeApproachesNdjson(approaches, { provider });
  if (uploadR2) {
    try {
      uploadRawToR2(nd.dumpId, nd.fileName, nd.abs, { local });
    } catch (e) {
      console.warn(JSON.stringify({ event: "r2_skip", error: String(e.message || e) }));
    }
  }

  const sqlRows = approaches.map((a) => approachSqlCells(approachToSqlRow(a)));
  const written = replaceSourceRows({
    table: "radar_approaches",
    source: provider,
    sourceColumn: "provider",
    columns: APPROACH_SQL_COLUMNS,
    rows: sqlRows,
    local,
    batchSize: 25,
    mode: replace ? "replace" : "upsert",
  });

  return {
    provider,
    rows: approaches.length,
    ndjson_bytes: nd.bytes,
    ...written,
  };
}

/** Estimate storage: geom + metadata. */
export function estimateStorageBytes(approaches) {
  return approaches.reduce((sum, a) => sum + Buffer.byteLength(JSON.stringify(a), "utf8"), 0);
}
