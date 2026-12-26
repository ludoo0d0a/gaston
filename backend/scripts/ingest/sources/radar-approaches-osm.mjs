/**
 * Ingest upstream road approaches from OSM (Geofabrik regional extract or fixture).
 *
 * Env / CLI via parent:
 *   RADAR_REGION=lorraine|alsace|pays-de-la-loire|luxembourg  (default lorraine)
 *   RADAR_LIMIT=50   optional cap for smoke runs
 *   OSM_FIXTURE=1    skip PBF download; use embedded XML
 *   OSM_PBF_PATH=... use an existing local PBF
 */
import { existsSync, mkdirSync, statSync } from "node:fs";
import { spawnSync } from "node:child_process";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { loadRadarsForRegion, REGIONS } from "../lib/loadRadars.mjs";
import {
  extractApproachesFromOsmXml,
  extractApproachesFromPbf,
  geofabrikUrl,
  osmFrExtractUrl,
  sampleOsmFixtureXml,
} from "../lib/osmExtractApproaches.mjs";
import { persistApproaches, estimateStorageBytes } from "../lib/writeApproaches.mjs";
import { PROVIDERS } from "../lib/radarApproachSchema.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");

export const id = "radar-approaches-osm";

/** Download PBF via curl (follows redirects; undici fetch often fails on Geofabrik). */
function curlDownload(url, dest, { ipv4 = false } = {}) {
  const args = [
    ...(ipv4 ? ["-4"] : []),
    "-fsSL",
    "--retry",
    "4",
    "--retry-delay",
    "6",
    "--retry-all-errors",
    "--connect-timeout",
    "30",
    "--max-time",
    "600",
    "-o",
    dest,
    url,
  ];
  const r = spawnSync("curl", args, { stdio: ["ignore", "inherit", "inherit"] });
  if (r.error) throw r.error;
  if (r.status !== 0) {
    throw new Error(`curl download failed status=${r.status} ${url}`);
  }
  const size = statSync(dest).size;
  if (size < 1_000_000) {
    throw new Error(`downloaded PBF too small (${size} bytes) — ${url}`);
  }
}

function downloadPbf(urls, dest) {
  mkdirSync(dirname(dest), { recursive: true });
  let lastErr = null;
  for (const url of urls) {
    for (const ipv4 of [false, true]) {
      try {
        console.log(JSON.stringify({ event: "pbf_download_try", url, ipv4 }));
        curlDownload(url, dest, { ipv4 });
        return dest;
      } catch (err) {
        lastErr = err;
        console.warn(
          JSON.stringify({
            event: "pbf_download_retry",
            url,
            ipv4,
            error: String(err?.message || err),
          }),
        );
      }
    }
  }
  throw lastErr || new Error(`curl download failed ${urls.join(" ")}`);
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
  const radarIds =
    options.ids != null
      ? options.ids
      : (process.env.RADAR_IDS || "").trim() || null;
  const fixture = options.fixture || process.env.OSM_FIXTURE === "1";

  const local = !process.argv.includes("--remote");
  const radars = await loadRadarsForRegion({
    bbox: region,
    limit: Number.isFinite(limit) ? limit : null,
    dumpId: id,
    includeLuxembourg: true,
    local,
    ids: radarIds,
  });
  console.log(
    JSON.stringify({
      event: "radars_loaded",
      region: regionName,
      count: radars.length,
      fixture,
      ids: radarIds || undefined,
      // D1 rows read ≈ bbox zones + overrides (+ tiny migration bookkeeping).
      // With RADAR_IDS: ≈ N zone PK reads (+ matching overrides), not the region scan.
      d1_read_estimate_zones: radars.length,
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
      const fallback = osmFrExtractUrl(region.geofabrik);
      console.log(JSON.stringify({ event: "pbf_download_start", url, fallback }));
      // GHA runners intermittently cannot connect to download.geofabrik.de.
      downloadPbf([fallback, url], pbfPath);
      console.log(
        JSON.stringify({
          event: "pbf_download_done",
          path: pbfPath,
          bytes: statSync(pbfPath).size,
        }),
      );
    }
    const overpassPad = Number(region.overpassPadDeg) || 0;
    const overpassBbox =
      overpassPad > 0
        ? {
            minLat: region.minLat - overpassPad,
            maxLat: region.maxLat + overpassPad,
            minLon: region.minLon - overpassPad,
            maxLon: region.maxLon + overpassPad,
          }
        : null;
    approaches = await extractApproachesFromPbf(pbfPath, radars, {
      datasetVersion,
      overpassBbox,
    });
  }

  const bytes = estimateStorageBytes(approaches);
  const withApproaches = new Set(approaches.map((a) => a.radar_id)).size;
  console.log(
    JSON.stringify({
      event: "approaches_built",
      provider: PROVIDERS.OSM,
      rows: approaches.length,
      radars: radars.length,
      radars_with_approaches: withApproaches,
      approx_bytes: bytes,
      snap_m: approaches.snapM ?? null,
      skip_reasons: approaches.skipReasons || null,
      // Persist: DELETE matching radar_ids (~legs) + upsert rows. Reads ≈ zones + deleted legs.
      d1_read_estimate_region:
        radars.length + approaches.length + withApproaches,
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
