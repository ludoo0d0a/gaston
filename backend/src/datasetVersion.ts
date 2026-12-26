/**
 * Radar dataset version for Cache API / ETag invalidation.
 * In-memory TTL avoids a D1 read on every map request; bump on ingest / overrides.
 */

export const RADAR_DATASET_VERSION_KEY = "radar_dataset_version";
export const DATASET_VERSION_MEMORY_TTL_MS = 60_000;

type Mem = { version: string; at: number };
let memory: Mem | null = null;

/** Test helper. */
export function clearDatasetVersionMemory(): void {
  memory = null;
}

export async function getDatasetVersion(env: Env): Promise<string> {
  const now = Date.now();
  if (
    memory &&
    now - memory.at < DATASET_VERSION_MEMORY_TTL_MS &&
    memory.version
  ) {
    return memory.version;
  }
  try {
    const row = await env.DB.prepare(
      `SELECT value FROM app_meta WHERE key = ? LIMIT 1`,
    )
      .bind(RADAR_DATASET_VERSION_KEY)
      .first<{ value: string }>();
    const version = String(row?.value || "1").trim() || "1";
    memory = { version, at: now };
    return version;
  } catch {
    // Migration not applied yet — stable fallback (still enables ETag within isolate).
    const version = memory?.version || "1";
    memory = { version, at: now };
    return version;
  }
}

/** Bump version (ingest / manual override). Returns the new version string. */
export async function bumpDatasetVersion(
  env: Env,
  reason = "manual",
): Promise<string> {
  const next = `${Date.now().toString(36)}-${reason.slice(0, 24)}`;
  const now = new Date().toISOString();
  try {
    await env.DB.prepare(
      `INSERT INTO app_meta (key, value, updated_at) VALUES (?, ?, ?)
       ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at`,
    )
      .bind(RADAR_DATASET_VERSION_KEY, next, now)
      .run();
  } catch {
    /* table missing — still update memory so this isolate invalidates */
  }
  memory = { version: next, at: Date.now() };
  return next;
}
