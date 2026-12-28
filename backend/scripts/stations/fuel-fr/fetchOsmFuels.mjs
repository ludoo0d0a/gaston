/**
 * Bulk OSM amenity=fuel brands for France — Geofabrik / openstreetmap.fr PBF + osmium.
 * No public Overpass (rate-limited / too slow for CI).
 *
 * Requires `osmium` on PATH (`apt-get install -y osmium-tool`).
 *
 * Sources (first that works):
 *   1. opts.pbfPath / OSM_PBF_PATH — local PBF
 *   2. opts.fuelsPbfPath / cached filtered fuels PBF
 *   3. Download France extract (Geofabrik preferred, openstreetmap.fr fallback)
 *      then `osmium tags-filter nwr/amenity=fuel`
 */
import { spawnSync } from "node:child_process";
import {
  createWriteStream,
  existsSync,
  mkdirSync,
  readFileSync,
  unlinkSync,
  statSync,
} from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { createInterface } from "node:readline";
import { createReadStream } from "node:fs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const DEFAULT_CACHE_DIR = join(BACKEND_ROOT, ".cache/fuel-fr/osm");

export const GEOFABRIK_FRANCE_PBF =
  "https://download.geofabrik.de/europe/france-latest.osm.pbf";
export const OSM_FR_FRANCE_PBF =
  "https://download.openstreetmap.fr/extracts/europe/france-latest.osm.pbf";

/** Regional extracts (openstreetmap.fr) — used when full-France download fails. */
export const OSM_FR_REGIONS = [
  "alsace",
  "aquitaine",
  "auvergne",
  "basse_normandie",
  "bourgogne",
  "bretagne",
  "centre",
  "champagne_ardenne",
  "corse",
  "franche_comte",
  "haute_normandie",
  "ile_de_france",
  "languedoc_roussillon",
  "limousin",
  "lorraine",
  "midi_pyrenees",
  "nord_pas_de_calais",
  "pays_de_la_loire",
  "picardie",
  "poitou_charentes",
  "provence_alpes_cote_d_azur",
  "rhone_alpes",
];

function requireOsmium() {
  const r = spawnSync("osmium", ["--version"], { encoding: "utf8" });
  if (r.status !== 0) {
    throw new Error(
      "osmium not found — install with: sudo apt-get install -y osmium-tool",
    );
  }
}

async function downloadToFile(url, dest, { timeoutMs = 600_000, onProgress } = {}) {
  mkdirSync(dirname(dest), { recursive: true });
  const res = await fetch(url, {
    headers: { "user-agent": "gaston-fuel-fr-brand-catalog/1.0" },
    signal: AbortSignal.timeout(timeoutMs),
  });
  if (!res.ok) throw new Error(`download ${url} → ${res.status}`);
  if (!res.body) throw new Error(`download ${url}: empty body`);
  const total = Number(res.headers.get("content-length") || 0);
  let received = 0;
  const reader = res.body.getReader();
  const file = createWriteStream(dest);
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      received += value.byteLength;
      if (!file.write(value)) {
        await new Promise((r) => file.once("drain", r));
      }
      if (total && received % (50 * 1024 * 1024) < value.byteLength) {
        onProgress?.({
          url,
          received,
          total,
          pct: Math.round((received / total) * 1000) / 10,
        });
      }
    }
    await new Promise((resolve, reject) => {
      file.end(() => resolve());
      file.on("error", reject);
    });
  } catch (e) {
    try {
      file.destroy();
      unlinkSync(dest);
    } catch {
      /* ignore */
    }
    throw e;
  }
  return dest;
}

function osmiumTagsFilter(inputPbf, outputPbf) {
  mkdirSync(dirname(outputPbf), { recursive: true });
  const r = spawnSync(
    "osmium",
    ["tags-filter", inputPbf, "nwr/amenity=fuel", "-o", outputPbf, "--overwrite"],
    { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 },
  );
  if (r.status !== 0) {
    throw new Error(
      `osmium tags-filter failed: ${(r.stderr || r.stdout || "").slice(0, 800)}`,
    );
  }
  return outputPbf;
}

function osmiumExportGeojsonSeq(inputPbf, outputPath) {
  const r = spawnSync(
    "osmium",
    ["export", inputPbf, "-f", "geojsonseq", "-o", outputPath, "--overwrite"],
    { encoding: "utf8", maxBuffer: 20 * 1024 * 1024 },
  );
  if (r.status !== 0) {
    throw new Error(
      `osmium export failed: ${(r.stderr || r.stdout || "").slice(0, 800)}`,
    );
  }
  return outputPath;
}

/** Approximate lon/lat from Point / LineString / Polygon / MultiPolygon. */
export function centroidLonLat(geom) {
  if (!geom?.type || !Array.isArray(geom.coordinates)) return null;
  if (geom.type === "Point") {
    const lon = Number(geom.coordinates[0]);
    const lat = Number(geom.coordinates[1]);
    return Number.isFinite(lat) && Number.isFinite(lon) ? { lat, lon } : null;
  }
  if (geom.type === "LineString") {
    const coords = geom.coordinates;
    if (!coords.length) return null;
    const mid = coords[Math.floor(coords.length / 2)];
    const lon = Number(mid[0]);
    const lat = Number(mid[1]);
    return Number.isFinite(lat) && Number.isFinite(lon) ? { lat, lon } : null;
  }
  let ring = null;
  if (geom.type === "Polygon") {
    ring = geom.coordinates[0];
  } else if (geom.type === "MultiPolygon") {
    ring = geom.coordinates[0]?.[0];
  }
  if (!Array.isArray(ring) || !ring.length) return null;
  let sx = 0;
  let sy = 0;
  for (const [x, y] of ring) {
    sx += Number(x);
    sy += Number(y);
  }
  const lon = sx / ring.length;
  const lat = sy / ring.length;
  return Number.isFinite(lat) && Number.isFinite(lon) ? { lat, lon } : null;
}

/**
 * Parse osmium geojsonseq export into brand rows.
 * @param {string} geojsonSeqPath
 */
export async function parseOsmFuelGeojsonSeq(geojsonSeqPath) {
  const out = [];
  const rl = createInterface({
    input: createReadStream(geojsonSeqPath, { encoding: "utf8" }),
    crlfDelay: Infinity,
  });
  for await (const line of rl) {
    // osmium geojsonseq prefixes records with RS (0x1E)
    const trimmed = line.replace(/^\u001e/, "").trim();
    if (!trimmed) continue;
    let feat;
    try {
      feat = JSON.parse(trimmed);
    } catch {
      continue;
    }
    const props = feat?.properties || {};
    const geom = feat?.geometry;
    const ll = centroidLonLat(geom);
    if (!ll) continue;
    const { lat, lon } = ll;
    out.push({
      lat,
      lon,
      brand: props.brand || props["brand:fr"] || null,
      name: props.name || props["name:fr"] || null,
      operator: props.operator || null,
    });
  }
  return out;
}

async function downloadFrancePbf(cacheDir, onProgress) {
  const dest = join(cacheDir, "france-latest.osm.pbf");
  if (existsSync(dest) && statSync(dest).size > 1_000_000_000) {
    onProgress?.({ cached: true, path: dest, bytes: statSync(dest).size });
    return dest;
  }
  const urls = [
    process.env.OSM_PBF_URL,
    GEOFABRIK_FRANCE_PBF,
    OSM_FR_FRANCE_PBF,
  ].filter(Boolean);
  let lastErr = null;
  for (const url of urls) {
    try {
      onProgress?.({ downloading: url });
      await downloadToFile(url, dest, { onProgress });
      return dest;
    } catch (e) {
      lastErr = e;
      onProgress?.({ download_failed: url, error: String(e?.message || e) });
      try {
        if (existsSync(dest)) unlinkSync(dest);
      } catch {
        /* ignore */
      }
    }
  }
  // Regional fallback (parallel-ish sequential downloads + merge via osmium cat)
  onProgress?.({ regional_fallback: true, regions: OSM_FR_REGIONS.length });
  const regionPbounds = [];
  for (const region of OSM_FR_REGIONS) {
    const url = `https://download.openstreetmap.fr/extracts/europe/france/${region}-latest.osm.pbf`;
    const regionPath = join(cacheDir, `region-${region}.osm.pbf`);
    try {
      if (!existsSync(regionPath) || statSync(regionPath).size < 1_000_000) {
        await downloadToFile(url, regionPath, { onProgress });
      }
      regionPbounds.push(regionPath);
    } catch (e) {
      onProgress?.({ region_failed: region, error: String(e?.message || e) });
    }
  }
  if (!regionPbounds.length) {
    throw lastErr || new Error("No OSM France PBF available");
  }
  const merged = join(cacheDir, "france-merged.osm.pbf");
  const cat = spawnSync(
    "osmium",
    ["cat", ...regionPbounds, "-o", merged, "--overwrite"],
    { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 },
  );
  if (cat.status !== 0) {
    // Process regions individually without merge
    return { regionPbounds };
  }
  return merged;
}

/**
 * @param {{
 *   cacheDir?: string,
 *   pbfPath?: string,
 *   fuelsPbfPath?: string,
 *   skipDownload?: boolean,
 *   onProgress?: Function,
 * }} [opts]
 */
export async function fetchOsmFuels(opts = {}) {
  requireOsmium();
  const cacheDir = opts.cacheDir || process.env.OSM_CACHE_DIR || DEFAULT_CACHE_DIR;
  mkdirSync(cacheDir, { recursive: true });

  const fuelsPbf =
    opts.fuelsPbfPath ||
    process.env.OSM_FUELS_PBF_PATH ||
    join(cacheDir, "france-fuels.osm.pbf");
  const geojsonSeq = join(cacheDir, "france-fuels.geojsonseq");

  let sourcePbf = opts.pbfPath || process.env.OSM_PBF_PATH || null;

  if (!existsSync(fuelsPbf) || statSync(fuelsPbf).size < 10_000) {
    if (!sourcePbf) {
      if (opts.skipDownload) {
        throw new Error("No OSM fuels PBF and skipDownload=true");
      }
      const downloaded = await downloadFrancePbf(cacheDir, opts.onProgress);
      if (downloaded && typeof downloaded === "object" && downloaded.regionPbounds) {
        // Filter each region then cat fuels
        const fuelParts = [];
        for (const regionPbf of downloaded.regionPbounds) {
          const part = join(
            cacheDir,
            `fuels-${regionPbf.split("/").pop()}`,
          );
          osmiumTagsFilter(regionPbf, part);
          fuelParts.push(part);
          opts.onProgress?.({ filtered_region: part });
        }
        const cat = spawnSync(
          "osmium",
          ["cat", ...fuelParts, "-o", fuelsPbf, "--overwrite"],
          { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 },
        );
        if (cat.status !== 0) {
          throw new Error(
            `osmium cat fuels failed: ${(cat.stderr || cat.stdout || "").slice(0, 800)}`,
          );
        }
      } else {
        sourcePbf = downloaded;
        opts.onProgress?.({ filtering: sourcePbf });
        osmiumTagsFilter(sourcePbf, fuelsPbf);
      }
    } else {
      opts.onProgress?.({ filtering: sourcePbf });
      osmiumTagsFilter(sourcePbf, fuelsPbf);
    }
  } else {
    opts.onProgress?.({ cached_fuels: fuelsPbf, bytes: statSync(fuelsPbf).size });
  }

  opts.onProgress?.({ exporting: fuelsPbf });
  osmiumExportGeojsonSeq(fuelsPbf, geojsonSeq);
  const fuels = await parseOsmFuelGeojsonSeq(geojsonSeq);
  opts.onProgress?.({ fuels: fuels.length });
  return fuels;
}

/** Kept for tests that previously imported chunk helpers — empty/no-op Overpass path removed. */
export function buildFranceChunks() {
  return [];
}
export const FRANCE_CHUNKS = [];
