/**
 * Bulk OSM amenity=fuel brands for France via regional PBF extracts + osmium.
 * No public Overpass. No single 5.9 GB France PBF.
 *
 * Flow:
 *   1. For each French region (openstreetmap.fr; Geofabrik tried first when available)
 *      HEAD for ETag → skip download when cache matches
 *   2. Parallel download (bounded) + `osmium tags-filter nwr/amenity=fuel`
 *   3. Export geojsonseq with type/id attributes; dedupe by osm type+id
 *   4. Persist fuels + cache meta keyed by extract ETag/Last-Modified
 *
 * Requires `osmium` on PATH (`apt-get install -y osmium-tool`).
 */
import { spawnSync } from "node:child_process";
import {
  createWriteStream,
  existsSync,
  mkdirSync,
  readFileSync,
  writeFileSync,
  unlinkSync,
  statSync,
} from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { createInterface } from "node:readline";
import { createReadStream } from "node:fs";
import { mapPool } from "../../lib/r2Http.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const DEFAULT_CACHE_DIR = join(BACKEND_ROOT, ".cache/fuel-fr/osm");

/** openstreetmap.fr regional extract names (22 regions covering France). */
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

/** Optional Geofabrik slug overrides (hyphenated). Missing → skip Geofabrik for that region. */
export const GEOFABRIK_REGION_SLUG = {
  alsace: "alsace",
  aquitaine: "aquitaine",
  auvergne: "auvergne",
  basse_normandie: "basse-normandie",
  bourgogne: "bourgogne",
  bretagne: "bretagne",
  centre: "centre",
  champagne_ardenne: "champagne-ardenne",
  corse: "corse",
  franche_comte: "franche-comte",
  haute_normandie: "haute-normandie",
  ile_de_france: "ile-de-france",
  languedoc_roussillon: "languedoc-roussillon",
  limousin: "limousin",
  lorraine: "lorraine",
  midi_pyrenees: "midi-pyrenees",
  nord_pas_de_calais: "nord-pas-de-calais",
  pays_de_la_loire: "pays-de-la-loire",
  picardie: "picardie",
  poitou_charentes: "poitou-charentes",
  provence_alpes_cote_d_azur: "provence-alpes-cote-d-azur",
  rhone_alpes: "rhone-alpes",
};

export function regionPbfUrls(region) {
  const urls = [];
  const gf = GEOFABRIK_REGION_SLUG[region];
  if (gf) {
    urls.push(
      `https://download.geofabrik.de/europe/france/${gf}-latest.osm.pbf`,
    );
  }
  urls.push(
    `https://download.openstreetmap.fr/extracts/europe/france/${region}-latest.osm.pbf`,
  );
  return urls;
}

function requireOsmium() {
  const r = spawnSync("osmium", ["--version"], { encoding: "utf8" });
  if (r.status !== 0) {
    throw new Error(
      "osmium not found — install with: sudo apt-get install -y osmium-tool",
    );
  }
}

async function headMeta(url, { timeoutMs = 30_000 } = {}) {
  try {
    const res = await fetch(url, {
      method: "HEAD",
      headers: { "user-agent": "gaston-fuel-fr-brand-catalog/1.0" },
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (!res.ok) return null;
    return {
      url,
      etag: (res.headers.get("etag") || "").replace(/"/g, "") || null,
      lastModified: res.headers.get("last-modified") || null,
      contentLength: Number(res.headers.get("content-length") || 0) || null,
    };
  } catch {
    return null;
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
      if (total && received % (40 * 1024 * 1024) < value.byteLength) {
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
  return {
    dest,
    etag: (res.headers.get("etag") || "").replace(/"/g, "") || null,
    lastModified: res.headers.get("last-modified") || null,
    bytes: received,
  };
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
  // Include type+id so we can dedupe; keep point/linestring/polygon geometries.
  const r = spawnSync(
    "osmium",
    [
      "export",
      inputPbf,
      "-f",
      "geojsonseq",
      "-a",
      "type,id",
      "-o",
      outputPath,
      "--overwrite",
    ],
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
 * Parse osmium geojsonseq export into brand rows (one entry per OSM element).
 * Dedupes by `${type}/${id}` when attributes are present.
 * @param {string} geojsonSeqPath
 */
export async function parseOsmFuelGeojsonSeq(geojsonSeqPath) {
  /** @type {Map<string, object>} */
  const byOsmId = new Map();
  let withoutId = 0;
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
    const ll = centroidLonLat(feat?.geometry);
    if (!ll) continue;
    const { lat, lon } = ll;
    const osmType = props.type || props["@type"] || null;
    const osmId = props.id != null ? String(props.id) : props["@id"] != null ? String(props["@id"]) : null;
    const refPrix =
      props["ref:FR:prix-carburants"] ||
      props["ref:FR:prix_carburants"] ||
      null;
    const row = {
      lat,
      lon,
      brand: props.brand || props["brand:fr"] || null,
      name: props.name || props["name:fr"] || null,
      operator: props.operator || null,
      osmType,
      osmId,
      refPrixCarburants: refPrix ? String(refPrix) : null,
    };
    if (osmType && osmId) {
      const key = `${osmType}/${osmId}`;
      if (!byOsmId.has(key)) byOsmId.set(key, row);
    } else {
      withoutId += 1;
      byOsmId.set(`anon/${withoutId}/${lat}/${lon}`, row);
    }
  }
  return [...byOsmId.values()];
}

function loadCacheMeta(cacheDir) {
  const path = join(cacheDir, "cache-meta.json");
  if (!existsSync(path)) return { regions: {}, builtAt: null };
  try {
    return JSON.parse(readFileSync(path, "utf8"));
  } catch {
    return { regions: {}, builtAt: null };
  }
}

function saveCacheMeta(cacheDir, meta) {
  writeFileSync(join(cacheDir, "cache-meta.json"), JSON.stringify(meta, null, 2));
}

/**
 * Ensure one region's fuels geojsonseq is up to date (ETag-aware).
 */
async function ensureRegionFuels(region, cacheDir, opts) {
  const regionDir = join(cacheDir, "regions", region);
  mkdirSync(regionDir, { recursive: true });
  const pbfPath = join(regionDir, "region.osm.pbf");
  const fuelsPbf = join(regionDir, "fuels.osm.pbf");
  const geojsonSeq = join(regionDir, "fuels.geojsonseq");
  const meta = opts.cacheMeta.regions[region] || {};

  const urls = regionPbfUrls(region);
  let remote = null;
  let chosenUrl = null;
  for (const url of urls) {
    remote = await headMeta(url);
    if (remote) {
      chosenUrl = url;
      break;
    }
  }
  if (!chosenUrl) {
    throw new Error(`No reachable PBF for region ${region}`);
  }

  const etagMatch =
    remote.etag &&
    meta.etag &&
    meta.etag === remote.etag &&
    existsSync(geojsonSeq) &&
    statSync(geojsonSeq).size > 0;
  const lmMatch =
    !remote.etag &&
    remote.lastModified &&
    meta.lastModified === remote.lastModified &&
    existsSync(geojsonSeq) &&
    statSync(geojsonSeq).size > 0;

  if (etagMatch || lmMatch) {
    opts.onProgress?.({
      region,
      cached: true,
      etag: remote.etag,
      lastModified: remote.lastModified,
    });
    return {
      region,
      geojsonSeq,
      etag: remote.etag,
      lastModified: remote.lastModified,
      url: chosenUrl,
      cached: true,
    };
  }

  opts.onProgress?.({ region, downloading: chosenUrl });
  const dl = await downloadToFile(chosenUrl, pbfPath, {
    onProgress: (p) => opts.onProgress?.({ region, ...p }),
  });
  opts.onProgress?.({ region, filtering: true });
  osmiumTagsFilter(pbfPath, fuelsPbf);
  osmiumExportGeojsonSeq(fuelsPbf, geojsonSeq);

  // Drop bulky raw regional PBF to save disk; keep fuels.pbf + geojsonseq.
  try {
    unlinkSync(pbfPath);
  } catch {
    /* ignore */
  }

  return {
    region,
    geojsonSeq,
    etag: dl.etag || remote.etag,
    lastModified: dl.lastModified || remote.lastModified,
    url: chosenUrl,
    cached: false,
    bytes: dl.bytes,
  };
}

/**
 * @param {{
 *   cacheDir?: string,
 *   regions?: string[],
 *   downloadConcurrency?: number,
 *   skipDownload?: boolean,
 *   onProgress?: Function,
 * }} [opts]
 */
export async function fetchOsmFuels(opts = {}) {
  requireOsmium();
  const cacheDir = opts.cacheDir || process.env.OSM_CACHE_DIR || DEFAULT_CACHE_DIR;
  mkdirSync(cacheDir, { recursive: true });
  const regions = opts.regions || OSM_FR_REGIONS;
  const downloadConcurrency = opts.downloadConcurrency ?? 4;
  const cacheMeta = loadCacheMeta(cacheDir);

  if (opts.skipDownload) {
    const fuelsPath = join(cacheDir, "france-fuels.geojsonseq");
    if (!existsSync(fuelsPath)) {
      throw new Error("No cached france-fuels.geojsonseq and skipDownload=true");
    }
    return parseOsmFuelGeojsonSeq(fuelsPath);
  }

  const regionResults = await mapPool(regions, downloadConcurrency, async (region) => {
    try {
      return await ensureRegionFuels(region, cacheDir, {
        cacheMeta,
        onProgress: opts.onProgress,
      });
    } catch (e) {
      opts.onProgress?.({
        region,
        error: String(e?.message || e),
      });
      return { region, error: String(e?.message || e) };
    }
  });

  const okRegions = regionResults.filter((r) => r && r.geojsonSeq && !r.error);
  if (!okRegions.length) {
    throw new Error("All regional OSM fuel extracts failed");
  }

  /** @type {Map<string, object>} */
  const merged = new Map();
  for (const r of okRegions) {
    const fuels = await parseOsmFuelGeojsonSeq(r.geojsonSeq);
    for (const f of fuels) {
      const key =
        f.osmType && f.osmId
          ? `${f.osmType}/${f.osmId}`
          : `xy/${f.lat.toFixed(5)},${f.lon.toFixed(5)}`;
      if (!merged.has(key)) merged.set(key, f);
    }
    cacheMeta.regions[r.region] = {
      etag: r.etag,
      lastModified: r.lastModified,
      url: r.url,
      cached: r.cached,
      fuelsFile: r.geojsonSeq,
    };
  }

  const all = [...merged.values()];
  const combinedPath = join(cacheDir, "france-fuels.geojsonseq");
  // Compact JSONL (no RS) for cache reuse / debugging
  writeFileSync(
    combinedPath,
    all
      .map((f) =>
        JSON.stringify({
          type: "Feature",
          geometry: { type: "Point", coordinates: [f.lon, f.lat] },
          properties: {
            type: f.osmType,
            id: f.osmId,
            brand: f.brand,
            name: f.name,
            operator: f.operator,
            "ref:FR:prix-carburants": f.refPrixCarburants,
          },
        }),
      )
      .join("\n") + "\n",
  );

  cacheMeta.builtAt = new Date().toISOString();
  cacheMeta.fuelCount = all.length;
  cacheMeta.withRefPrix = all.filter((f) => f.refPrixCarburants).length;
  saveCacheMeta(cacheDir, cacheMeta);

  opts.onProgress?.({
    fuels: all.length,
    withRefPrix: cacheMeta.withRefPrix,
    regionsOk: okRegions.length,
    regionsFailed: regionResults.length - okRegions.length,
  });
  return all;
}

/** Retired Overpass helpers (kept so old imports don't break). */
export function buildFranceChunks() {
  return [];
}
export const FRANCE_CHUNKS = [];
