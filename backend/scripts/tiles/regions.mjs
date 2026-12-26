/**
 * Geofabrik region registry for tile manifest stats (mirrors loadRadars.mjs REGIONS).
 * Luxembourg = one region (cantons not split — cheap).
 */

function fr(name, minLat, maxLat, minLon, maxLon) {
  return { key: name, country: "FR", minLat, maxLat, minLon, maxLon, label: name };
}

/** @type {Array<{ key: string, country: string, minLat: number, maxLat: number, minLon: number, maxLon: number, label: string }>} */
export const PIPELINE_REGIONS = [
  fr("alsace", 47.25, 49.25, 6.7, 8.35),
  fr("aquitaine", 42.7, 45.8, -1.9, 1.3),
  fr("auvergne", 44.5, 46.9, 1.9, 4.6),
  fr("basse-normandie", 48.2, 49.85, -2.1, 0.6),
  fr("bourgogne", 46.0, 48.5, 2.7, 5.6),
  fr("bretagne", 47.15, 48.95, -5.25, -0.95),
  fr("centre", 46.2, 49.0, -0.1, 3.3),
  fr("champagne-ardenne", 47.7, 50.2, 3.2, 6.0),
  fr("corse", 41.25, 43.1, 8.4, 9.7),
  fr("franche-comte", 46.1, 48.4, 5.2, 7.3),
  fr("guadeloupe", 15.8, 16.55, -61.85, -60.95),
  fr("guyane", 2.05, 5.85, -54.65, -51.55),
  fr("haute-normandie", 48.6, 50.15, -0.05, 2.0),
  fr("ile-de-france", 48.05, 49.3, 1.3, 3.7),
  fr("languedoc-roussillon", 42.25, 45.2, 1.6, 5.0),
  fr("limousin", 44.8, 46.6, 0.5, 2.7),
  fr("lorraine", 47.95, 49.7, 4.9, 7.35),
  fr("martinique", 14.35, 14.9, -61.25, -60.8),
  fr("midi-pyrenees", 42.2, 45.2, -0.4, 4.1),
  fr("nord-pas-de-calais", 49.9, 51.15, 1.4, 4.4),
  fr("pays-de-la-loire", 46.1, 48.7, -2.7, 1.1),
  fr("picardie", 48.7, 50.5, 1.3, 4.4),
  fr("poitou-charentes", 44.9, 47.3, -1.8, 1.3),
  fr("provence-alpes-cote-d-azur", 42.8, 45.2, 4.1, 7.9),
  fr("reunion", -21.45, -20.8, 55.15, 55.9),
  fr("rhone-alpes", 44.0, 46.6, 3.7, 7.3),
  {
    key: "luxembourg",
    country: "LU",
    minLat: 49.44,
    maxLat: 50.19,
    minLon: 5.73,
    maxLon: 6.53,
    label: "luxembourg",
  },
];

function inBox(lat, lon, b) {
  return lat >= b.minLat && lat <= b.maxLat && lon >= b.minLon && lon <= b.maxLon;
}

function bboxArea(b) {
  return Math.max(0, b.maxLat - b.minLat) * Math.max(0, b.maxLon - b.minLon);
}

/** Overlapping Geofabrik boxes (e.g. champagne-ardenne ∩ lorraine): prefer smallest area. */
function findFrRegion(nLat, nLon) {
  let best = null;
  let bestArea = Infinity;
  for (const r of PIPELINE_REGIONS) {
    if (r.key === "luxembourg") continue;
    if (!inBox(nLat, nLon, r)) continue;
    const area = bboxArea(r);
    if (area < bestArea) {
      best = r.key;
      bestArea = area;
    }
  }
  return best;
}

/**
 * Assign a radar to a Geofabrik pipeline region.
 * Border FR radars (Audun…) sit inside the LU bbox — id/country wins over overlap.
 */
export function regionForPoint(lat, lon, radarId = "", country = "") {
  const id = String(radarId || "");
  const cc = String(country || "").toUpperCase();
  const preferLu =
    id.startsWith("lu_") ||
    id.startsWith("osm_node_") ||
    cc === "LU";
  const preferFr = id.startsWith("fr_") || cc === "FR";
  const nLat = Number(lat);
  const nLon = Number(lon);

  if (!Number.isFinite(nLat) || !Number.isFinite(nLon)) {
    if (preferLu) return "luxembourg";
    if (preferFr) return "lorraine";
    return null;
  }

  if (preferFr) {
    return findFrRegion(nLat, nLon) || "lorraine";
  }

  if (preferLu) {
    const lu = PIPELINE_REGIONS.find((r) => r.key === "luxembourg");
    if (lu && inBox(nLat, nLon, lu)) return "luxembourg";
    if (id.startsWith("lu_")) return "luxembourg";
  }

  const fr = findFrRegion(nLat, nLon);
  if (fr) return fr;
  const lu = PIPELINE_REGIONS.find((r) => r.key === "luxembourg");
  if (lu && inBox(nLat, nLon, lu)) return "luxembourg";
  return null;
}

export function regionMeta(key) {
  return PIPELINE_REGIONS.find((r) => r.key === key) || null;
}

export function emptyRegionStats(key, country, status = "pending") {
  return {
    region: key,
    country,
    label: key,
    radars: 0,
    with_approaches: 0,
    coverage_pct: 0,
    single_sens: 0,
    double_sens: 0,
    overrides: 0,
    missing_address: 0,
    last_computed_at: null,
    status,
    dataset_version: null,
    github_run_url: null,
  };
}
