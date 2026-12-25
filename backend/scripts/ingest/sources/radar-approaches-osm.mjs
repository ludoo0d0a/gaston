/**
 * Ingest upstream road approaches from OSM (Geofabrik regional extract or fixture).
 *
 * Env / CLI via parent:
 *   RADAR_REGION=lorraine|alsace|pays-de-la-loire  (default lorraine)
 *   RADAR_LIMIT=50   optional cap for smoke runs
 *   OSM_FIXTURE=1    skip PBF download; use embedded XML
 *   OSM_PBF_PATH=... use an existing local PBF
 */
import { createWriteStream, existsSync, mkdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { pipeline } from "node:stream/promises";
import { Readable } from "node:stream";
import { loadFranceRadars, REGIONS } from "../lib/loadRadars.mjs";
import {
  extractApproachesFromOsmXml,
  extractApproachesFromPbf,
  geofabrikUrl,
  sampleOsmFixtureXml,
} from "../lib/osmExtractApproaches.mjs";
import { persistApproaches, estimateStorageBytes } from "../lib/writeApproaches.mjs";
import { PROVIDERS } from "../lib/radarApproachSchema.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");

export const id = "radar-approaches-osm";

async function downloadPbf(url, dest) {
  mkdirSync(dirname(dest), { recursive: true });
  const res = await fetch(url);
  if (!res.ok) throw new Error(`download failed ${res.status} ${url}`);
  await pipeline(Readable.fromWeb(res.body), createWriteStream(dest));
  return dest;
}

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
  const fixture = options.fixture || process.env.OSM_FIXTURE === "1";

  const radars = await loadFranceRadars({
    bbox: region,
    limit: Number.isFinite(limit) ? limit : null,
    dumpId: id,
  });
  console.log(
    JSON.stringify({
      event: "radars_loaded",
      region: regionName,
      count: radars.length,
      fixture,
    }),
  );

  let approaches;
  const datasetVersion = new Date().toISOString().slice(0, 10);

  if (fixture) {
    // Always pair the embedded OSM XML with a co-located synthetic radar.
    const fixtureRadars = [
      { id: "fr_radar_fixture", lat: 48.694, lon: 6.184, vma: 50 },
    ];
    approaches = extractApproachesFromOsmXml(sampleOsmFixtureXml(), fixtureRadars, {
      datasetVersion: `${datasetVersion}-fixture`,
    });
  } else if (radars.length === 0) {
    approaches = [];
  } else {
    const cachePbf = join(
      BACKEND_ROOT,
      ".cache/pbf",
      `${regionName}-latest.osm.pbf`,
    );
    const pbfPath = options.pbfPath || process.env.OSM_PBF_PATH || cachePbf;
    if (!existsSync(pbfPath)) {
      const url = geofabrikUrl(region.geofabrik);
      console.log(JSON.stringify({ event: "pbf_download_start", url }));
      await downloadPbf(url, pbfPath);
      console.log(JSON.stringify({ event: "pbf_download_done", path: pbfPath }));
    }
    approaches = extractApproachesFromPbf(pbfPath, radars, { datasetVersion });
  }

  const bytes = estimateStorageBytes(approaches);
  console.log(
    JSON.stringify({
      event: "approaches_built",
      provider: PROVIDERS.OSM,
      rows: approaches.length,
      approx_bytes: bytes,
    }),
  );

  return {
    table: "radar_approaches",
    source: PROVIDERS.OSM,
    provider: PROVIDERS.OSM,
    rows: approaches,
    region: regionName,
  };
}

/** Called from run.mjs after parse — writes D1 + R2. */
export async function writeResult(result, { local, replace }) {
  return persistApproaches(result.rows, {
    provider: PROVIDERS.OSM,
    local,
    replace,
  });
}
