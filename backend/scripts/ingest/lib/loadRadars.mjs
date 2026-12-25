/**
 * Load French fixed radars (data.gouv CSV) and optionally filter by bbox / sample size.
 */
import { fetchJson, fetchText } from "./fetch.mjs";
import { saveRawDump } from "./cache.mjs";

const DATASET_API =
  "https://www.data.gouv.fr/api/1/datasets/liste-des-radars-fixes-en-france/";
const FALLBACK_CSV =
  "https://static.data.gouv.fr/resources/liste-des-radars-fixes-en-france/20251230-134204/jeu-de-donnees-liste-des-radars-fixes-en-france-12-2025.csv";

/** Named sample regions small enough for GHA (Geofabrik extracts). */
export const REGIONS = {
  lorraine: {
    minLat: 48.3,
    maxLat: 49.65,
    minLon: 5.0,
    maxLon: 7.25,
    // Geofabrik nested path (old …/lorraine-latest.osm.pbf redirects / can break fetch).
    geofabrik: "europe/france/lorraine/lorraine-latest.osm.pbf",
  },
  alsace: {
    minLat: 47.4,
    maxLat: 49.1,
    minLon: 6.8,
    maxLon: 8.3,
    geofabrik: "europe/france/alsace/alsace-latest.osm.pbf",
  },
  "pays-de-la-loire": {
    minLat: 46.2,
    maxLat: 48.6,
    minLon: -2.6,
    maxLon: 1.0,
    geofabrik: "europe/france/pays-de-la-loire/pays-de-la-loire-latest.osm.pbf",
  },
};

async function resolveCsvUrl() {
  try {
    const root = await fetchJson(DATASET_API, { label: "france-radars-dataset" });
    const resources = Array.isArray(root.resources) ? root.resources : [];
    const csvs = resources.filter((r) => {
      const format = String(r.format || "").toLowerCase();
      const mime = String(r.mime || "").toLowerCase();
      return format === "csv" || mime.includes("csv");
    });
    csvs.sort((a, b) =>
      String(b.last_modified || b.created_at || "").localeCompare(
        String(a.last_modified || a.created_at || ""),
      ),
    );
    if (csvs[0]?.url) return csvs[0].url;
  } catch {
    /* fallback */
  }
  return FALLBACK_CSV;
}

export async function loadFranceRadars({ bbox = null, limit = null, dumpId = "radar-approaches" } = {}) {
  const url = await resolveCsvUrl();
  const csvText = await fetchText(url, { label: "france-radars-csv" });
  saveRawDump(dumpId, "radars.csv", csvText);

  const lines = csvText
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);
  if (lines.length === 0) return [];

  let idIdx = 0;
  let typeIdx = 1;
  let vmaIdx = 3;
  let latIdx = 4;
  let lonIdx = 5;
  const header = lines[0].split(";").map((h) => h.trim().toLowerCase());
  header.forEach((colName, idx) => {
    if (colName.includes("numéro") || colName.includes("numero") || colName === "id")
      idIdx = idx;
    else if (colName.includes("type")) typeIdx = idx;
    else if (colName.includes("vma") || colName.includes("vitesse")) vmaIdx = idx;
    else if (colName.includes("lat")) latIdx = idx;
    else if (colName.includes("long") || colName.includes("lon")) lonIdx = idx;
  });

  const radars = [];
  for (let i = 1; i < lines.length; i++) {
    const parts = lines[i].split(";").map((p) => p.trim());
    if (parts.length <= Math.max(latIdx, lonIdx)) continue;
    const rid = parts[idIdx];
    if (!rid) continue;
    const lat = Number(String(parts[latIdx] || "").replace("+", "").replace(",", "."));
    const lon = Number(String(parts[lonIdx] || "").replace("+", "").replace(",", "."));
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
    if (bbox) {
      if (lat < bbox.minLat || lat > bbox.maxLat || lon < bbox.minLon || lon > bbox.maxLon) {
        continue;
      }
    }
    const vmaRaw = parts[vmaIdx] || "NA";
    const vma = Number.parseInt(vmaRaw, 10);
    radars.push({
      id: `fr_radar_${rid}`,
      lat,
      lon,
      vma: Number.isFinite(vma) ? vma : null,
      type: parts[typeIdx] || "FIXE",
    });
    if (limit != null && radars.length >= limit) break;
  }
  return radars;
}
