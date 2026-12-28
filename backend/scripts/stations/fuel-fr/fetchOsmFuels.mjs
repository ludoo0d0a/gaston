/**
 * Fetch OSM amenity=fuel points with brand/name/operator for France (chunked Overpass).
 * Failures return [] so brand catalog still runs on heuristics + previous + gas-api.
 */
const OVERPASS_URLS = [
  "https://overpass-api.de/api/interpreter",
  "https://lz4.overpass-api.de/api/interpreter",
  "https://overpass.kumi.systems/api/interpreter",
  "https://overpass.openstreetmap.ru/api/interpreter",
];

/**
 * Finer mainland FR + Corsica bbox chunks to stay under Overpass timeouts / 429s.
 * ~2°×3° cells.
 */
export function buildFranceChunks() {
  const chunks = [];
  for (let lat = 41.3; lat < 51.2; lat += 1.6) {
    for (let lon = -5.2; lon < 9.6; lon += 2.4) {
      chunks.push({
        minLat: lat,
        maxLat: Math.min(lat + 1.6, 51.2),
        minLon: lon,
        maxLon: Math.min(lon + 2.4, 9.6),
      });
    }
  }
  return chunks;
}

export const FRANCE_CHUNKS = buildFranceChunks();

function buildQuery(chunk) {
  const { minLat, maxLat, minLon, maxLon } = chunk;
  return `
[out:json][timeout:120];
(
  node["amenity"="fuel"](${minLat},${minLon},${maxLat},${maxLon});
  way["amenity"="fuel"](${minLat},${minLon},${maxLat},${maxLon});
);
out center tags;
`.trim();
}

function parseElements(json) {
  const out = [];
  for (const el of json?.elements || []) {
    const tags = el.tags || {};
    const lat = el.lat ?? el.center?.lat;
    const lon = el.lon ?? el.center?.lon;
    if (lat == null || lon == null) continue;
    out.push({
      lat: Number(lat),
      lon: Number(lon),
      brand: tags.brand || tags["brand:fr"] || null,
      name: tags.name || tags["name:fr"] || null,
      operator: tags.operator || null,
    });
  }
  return out;
}

async function postOverpass(query, { attempt = 0 } = {}) {
  let lastErr = null;
  const urls = [...OVERPASS_URLS];
  // Rotate starting mirror by attempt
  for (let i = 0; i < urls.length; i++) {
    const url = urls[(i + attempt) % urls.length];
    try {
      const res = await fetch(url, {
        method: "POST",
        headers: {
          "content-type": "application/x-www-form-urlencoded",
          "user-agent": "gaston-fuel-fr-brand-catalog/1.0 (contact: gaston-ci)",
        },
        body: `data=${encodeURIComponent(query)}`,
      });
      if (res.status === 429 || res.status === 504 || res.status === 502) {
        lastErr = new Error(`Overpass ${res.status}`);
        await new Promise((r) => setTimeout(r, 2000 + attempt * 1000));
        continue;
      }
      if (!res.ok) {
        lastErr = new Error(`Overpass ${res.status}`);
        continue;
      }
      return await res.json();
    } catch (e) {
      lastErr = e;
    }
  }
  throw lastErr || new Error("Overpass failed");
}

/**
 * @param {{ chunks?: object[], sleepMs?: number, retries?: number, onProgress?: Function }} [opts]
 */
export async function fetchOsmFuels(opts = {}) {
  const chunks = opts.chunks || FRANCE_CHUNKS;
  const sleepMs = opts.sleepMs ?? 2500;
  const retries = opts.retries ?? 2;
  const all = [];
  for (let i = 0; i < chunks.length; i++) {
    const chunk = chunks[i];
    let parsed = null;
    let lastError = null;
    for (let attempt = 0; attempt <= retries; attempt++) {
      try {
        const json = await postOverpass(buildQuery(chunk), { attempt });
        parsed = parseElements(json);
        break;
      } catch (e) {
        lastError = e;
        await new Promise((r) => setTimeout(r, 3000 * (attempt + 1)));
      }
    }
    if (parsed) {
      all.push(...parsed);
      opts.onProgress?.({ index: i, total: chunks.length, count: parsed.length });
    } else {
      opts.onProgress?.({
        index: i,
        total: chunks.length,
        error: String(lastError?.message || lastError),
      });
    }
    if (i < chunks.length - 1 && sleepMs > 0) {
      await new Promise((r) => setTimeout(r, sleepMs));
    }
  }
  return all;
}
