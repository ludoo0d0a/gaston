/**
 * Optional Gas API (gas-api.ovh) brand crawl — match official station ids.
 * Best-effort: Cloudflare challenges / rate limits must not fail the catalog.
 */
const BASE = "https://gas-api.ovh";

/** ~50–80 km grid over mainland FR for radius=75 searches. */
export function franceGridPoints() {
  const points = [];
  for (let lat = 42.0; lat <= 51.0; lat += 0.7) {
    for (let lon = -4.8; lon <= 8.2; lon += 0.9) {
      points.push({ lat: Math.round(lat * 1000) / 1000, lon: Math.round(lon * 1000) / 1000 });
    }
  }
  return points;
}

function parseBrand(obj) {
  const b = obj?.brand;
  if (b && typeof b === "object") return b.name || null;
  if (typeof b === "string" && b && b !== "null") return b;
  return null;
}

/**
 * @param {{ points?: Array<{lat:number,lon:number}>, radiusKm?: number, limit?: number, sleepMs?: number, fetchImpl?: typeof fetch, onProgress?: Function }} [opts]
 */
export async function fetchGasApiBrands(opts = {}) {
  const points = opts.points || franceGridPoints();
  const radiusKm = opts.radiusKm ?? 75;
  const limit = opts.limit ?? 100;
  const sleepMs = opts.sleepMs ?? 400;
  const fetchImpl = opts.fetchImpl || fetch;
  const byId = new Map();

  for (let i = 0; i < points.length; i++) {
    const p = points[i];
    try {
      const res = await fetchImpl(`${BASE}/api/station-search`, {
        method: "POST",
        headers: {
          "content-type": "application/json",
          accept: "application/json",
          "user-agent": "gaston-fuel-fr-brand-catalog/1.0",
        },
        body: JSON.stringify({
          latitude: p.lat,
          longitude: p.lon,
          radius: radiusKm,
          limit,
          offset: 0,
        }),
      });
      if (!res.ok) {
        opts.onProgress?.({ index: i, total: points.length, status: res.status });
        continue;
      }
      const text = await res.text();
      if (text.includes("Just a moment") || text.trim().startsWith("<!DOCTYPE")) {
        opts.onProgress?.({ index: i, total: points.length, blocked: true });
        break;
      }
      let data;
      try {
        data = JSON.parse(text);
      } catch {
        continue;
      }
      const arr = Array.isArray(data)
        ? data
        : data?.["hydra:member"] || data?.data || data?.stations || [];
      for (const st of arr) {
        const id = st?.id != null ? String(st.id) : null;
        if (!id) continue;
        const brand = parseBrand(st);
        if (!brand) continue;
        byId.set(id, { id, brand, name: st.name || null });
      }
      opts.onProgress?.({
        index: i,
        total: points.length,
        unique: byId.size,
      });
    } catch (e) {
      opts.onProgress?.({
        index: i,
        total: points.length,
        error: String(e?.message || e),
      });
    }
    if (sleepMs > 0 && i < points.length - 1) {
      await new Promise((r) => setTimeout(r, sleepMs));
    }
  }

  return [...byId.values()];
}
