/**
 * Pick a Geofabrik region key for a single-radar OSM recompute.
 * Bboxes mirror backend/scripts/ingest/lib/loadRadars.mjs REGIONS (padded).
 */

/** @type {Record<string, { minLat: number, maxLat: number, minLon: number, maxLon: number }>} */
const REGIONS = {
  luxembourg: { minLat: 49.44, maxLat: 50.19, minLon: 5.7, maxLon: 6.53 },
  lorraine: { minLat: 47.95, maxLat: 49.7, minLon: 4.9, maxLon: 7.35 },
  alsace: { minLat: 47.25, maxLat: 49.25, minLon: 6.7, maxLon: 8.35 },
  "champagne-ardenne": { minLat: 47.7, maxLat: 50.2, minLon: 3.2, maxLon: 6.0 },
  "franche-comte": { minLat: 46.1, maxLat: 48.4, minLon: 5.2, maxLon: 7.3 },
  "ile-de-france": { minLat: 48.05, maxLat: 49.3, minLon: 1.3, maxLon: 3.7 },
  "nord-pas-de-calais": { minLat: 49.9, maxLat: 51.15, minLon: 1.4, maxLon: 4.4 },
  picardie: { minLat: 48.7, maxLat: 50.5, minLon: 1.3, maxLon: 4.4 },
  "haute-normandie": { minLat: 48.6, maxLat: 50.15, minLon: -0.05, maxLon: 2.0 },
  "basse-normandie": { minLat: 48.2, maxLat: 49.85, minLon: -2.1, maxLon: 0.6 },
  bretagne: { minLat: 47.15, maxLat: 48.95, minLon: -5.25, maxLon: -0.95 },
  "pays-de-la-loire": { minLat: 46.1, maxLat: 48.7, minLon: -2.7, maxLon: 1.1 },
  centre: { minLat: 46.2, maxLat: 49.0, minLon: -0.1, maxLon: 3.3 },
  bourgogne: { minLat: 46.0, maxLat: 48.5, minLon: 2.7, maxLon: 5.6 },
  "rhone-alpes": { minLat: 44.0, maxLat: 46.6, minLon: 3.7, maxLon: 7.3 },
  auvergne: { minLat: 44.5, maxLat: 46.9, minLon: 1.9, maxLon: 4.6 },
  limousin: { minLat: 44.8, maxLat: 46.6, minLon: 0.5, maxLon: 2.7 },
  aquitaine: { minLat: 42.7, maxLat: 45.8, minLon: -1.9, maxLon: 1.3 },
  "poitou-charentes": { minLat: 44.9, maxLat: 47.3, minLon: -1.8, maxLon: 1.3 },
  "midi-pyrenees": { minLat: 42.2, maxLat: 45.2, minLon: -0.4, maxLon: 4.1 },
  "languedoc-roussillon": { minLat: 42.25, maxLat: 45.2, minLon: 1.6, maxLon: 5.0 },
  "provence-alpes-cote-d-azur": { minLat: 42.8, maxLat: 45.2, minLon: 4.1, maxLon: 7.9 },
  corse: { minLat: 41.25, maxLat: 43.1, minLon: 8.4, maxLon: 9.7 },
  guadeloupe: { minLat: 15.8, maxLat: 16.55, minLon: -61.85, maxLon: -60.95 },
  martinique: { minLat: 14.35, maxLat: 14.9, minLon: -61.25, maxLon: -60.8 },
  guyane: { minLat: 2.05, maxLat: 5.85, minLon: -54.65, maxLon: -51.55 },
  reunion: { minLat: -21.45, maxLat: -20.8, minLon: 55.15, maxLon: 55.9 },
};

function inBbox(lat, lon, b) {
  return lat >= b.minLat && lat <= b.maxLat && lon >= b.minLon && lon <= b.maxLon;
}

/**
 * @param {number} lat
 * @param {number} lon
 * @param {string} [radarId]
 * @returns {string | null}
 */
export function pickGeofabrikRegion(lat, lon, radarId = "") {
  const id = String(radarId || "");
  if (id.startsWith("lu_") || id.startsWith("osm_node_")) return "luxembourg";
  const nLat = Number(lat);
  const nLon = Number(lon);
  if (!Number.isFinite(nLat) || !Number.isFinite(nLon)) {
    return id.startsWith("fr_") ? "lorraine" : null;
  }
  // Prefer LU when in overlap, then first FR region hit.
  if (inBbox(nLat, nLon, REGIONS.luxembourg)) return "luxembourg";
  for (const [key, box] of Object.entries(REGIONS)) {
    if (key === "luxembourg") continue;
    if (inBbox(nLat, nLon, box)) return key;
  }
  return id.startsWith("fr_") ? "lorraine" : null;
}
