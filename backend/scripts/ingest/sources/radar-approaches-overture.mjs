/**
 * Ingest upstream road approaches from Overture Maps (DuckDB + GeoParquet bbox).
 *
 * Env:
 *   RADAR_REGION=lorraine|alsace|pays-de-la-loire|luxembourg
 *   RADAR_LIMIT=50
 *   OVERTURE_FIXTURE=1   offline sample rows (no DuckDB/S3)
 *   OVERTURE_RELEASE=2026-12-16.0
 */
import { loadRadarsForRegion, REGIONS } from "../lib/loadRadars.mjs";
import { extractApproachesForRadars, DEFAULT_OVERTURE_RELEASE } from "../lib/overtureExtractApproaches.mjs";
import { persistApproaches, estimateStorageBytes } from "../lib/writeApproaches.mjs";
import { PROVIDERS } from "../lib/radarApproachSchema.mjs";

export const id = "radar-approaches-overture";

export async function ingest(options = {}) {
  const regionName = options.region || process.env.RADAR_REGION || "lorraine";
  const region = REGIONS[regionName];
  if (!region) {
    throw new Error(`Unknown RADAR_REGION=${regionName}; known: ${Object.keys(REGIONS).join(", ")}`);
  }
  const limitEnv = process.env.RADAR_LIMIT;
  const limit =
    options.limit != null
      ? options.limit
      : limitEnv
        ? Number(limitEnv)
        : null;
  const fixture = options.fixture || process.env.OVERTURE_FIXTURE === "1";
  const release =
    options.release || process.env.OVERTURE_RELEASE || DEFAULT_OVERTURE_RELEASE;

  const radars = await loadRadarsForRegion({
    bbox: region,
    limit: Number.isFinite(limit) ? limit : null,
    dumpId: id,
    includeLuxembourg: true,
  });
  console.log(
    JSON.stringify({
      event: "radars_loaded",
      region: regionName,
      count: radars.length,
      fixture,
      release,
    }),
  );

  const approaches = extractApproachesForRadars(radars, {
    release,
    fixture: fixture || radars.length === 0,
  });
  const bytes = estimateStorageBytes(approaches);
  console.log(
    JSON.stringify({
      event: "approaches_built",
      provider: PROVIDERS.OVERTURE,
      rows: approaches.length,
      approx_bytes: bytes,
    }),
  );

  return {
    table: "radar_approaches",
    source: PROVIDERS.OVERTURE,
    provider: PROVIDERS.OVERTURE,
    rows: approaches,
    region: regionName,
    release,
  };
}

export async function writeResult(result, { local, replace }) {
  return persistApproaches(result.rows, {
    provider: PROVIDERS.OVERTURE,
    local,
    replace,
  });
}
