/**
 * Bump app_meta.radar_dataset_version after a successful radar ingest.
 * Invalidates Worker Cache API / ETag / browser IDB keys that embed the version.
 */
import { runSql, sqlString } from "./d1.mjs";
import { queryD1 } from "./d1Query.mjs";

const KEY = "radar_dataset_version";

export function bumpDatasetVersion({ local = false, reason = "ingest" } = {}) {
  const next = `${Date.now().toString(36)}-${String(reason).slice(0, 24)}`;
  const now = new Date().toISOString();
  try {
    runSql(
      `CREATE TABLE IF NOT EXISTS app_meta (
         key TEXT PRIMARY KEY NOT NULL,
         value TEXT NOT NULL,
         updated_at TEXT NOT NULL
       );`,
      local,
    );
    runSql(
      `INSERT INTO app_meta (key, value, updated_at) VALUES (${sqlString(KEY)}, ${sqlString(next)}, ${sqlString(now)})
       ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at;`,
      local,
    );
    console.log(
      JSON.stringify({
        event: "dataset_version_bump",
        key: KEY,
        version: next,
        reason,
        local: Boolean(local),
      }),
    );
    return next;
  } catch (err) {
    console.warn(
      JSON.stringify({
        event: "dataset_version_bump_skip",
        error: String(err?.message || err),
      }),
    );
    return null;
  }
}

export function readDatasetVersion({ local = false } = {}) {
  try {
    const rows = queryD1(
      `SELECT value FROM app_meta WHERE key = ${sqlString(KEY)} LIMIT 1`,
      { local },
    );
    return rows?.[0]?.value ?? null;
  } catch {
    return null;
  }
}
