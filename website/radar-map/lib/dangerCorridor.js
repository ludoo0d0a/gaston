/**
 * Buffer an approach LineString into a closed corridor polygon (lon/lat rings).
 * Mirrors backend/src/dangerCorridor.ts and shared RadarRoadCorridorCalculator (±35 m).
 */

const EARTH_M = 6_371_000;
export const HALF_WIDTH_M = 35;

function toRad(d) {
  return (d * Math.PI) / 180;
}

function toDeg(r) {
  return (r * 180) / Math.PI;
}

function bearingDeg(lat1, lon1, lat2, lon2) {
  const φ1 = toRad(lat1);
  const φ2 = toRad(lat2);
  const Δλ = toRad(lon2 - lon1);
  const y = Math.sin(Δλ) * Math.cos(φ2);
  const x =
    Math.cos(φ1) * Math.sin(φ2) - Math.sin(φ1) * Math.cos(φ2) * Math.cos(Δλ);
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

function offsetMeters(lat, lon, bearing, distanceM) {
  const δ = distanceM / EARTH_M;
  const θ = toRad(bearing);
  const φ1 = toRad(lat);
  const λ1 = toRad(lon);
  const φ2 = Math.asin(
    Math.sin(φ1) * Math.cos(δ) + Math.cos(φ1) * Math.sin(δ) * Math.cos(θ),
  );
  const λ2 =
    λ1 +
    Math.atan2(
      Math.sin(θ) * Math.sin(δ) * Math.cos(φ1),
      Math.cos(δ) - Math.sin(φ1) * Math.sin(φ2),
    );
  return [toDeg(λ2), toDeg(φ2)];
}

/** Path as [lon, lat][] ordered toward the radar → closed ring [lon, lat][]. */
export function bufferApproachPath(pathLonLat, halfWidthM = HALF_WIDTH_M) {
  if (!Array.isArray(pathLonLat) || pathLonLat.length < 2) return [];
  const left = [];
  const right = [];
  for (let i = 0; i < pathLonLat.length - 1; i++) {
    const [lon1, lat1] = pathLonLat[i];
    const [lon2, lat2] = pathLonLat[i + 1];
    if (
      ![lon1, lat1, lon2, lat2].every((n) => Number.isFinite(n)) ||
      (lon1 === lon2 && lat1 === lat2)
    ) {
      continue;
    }
    const seg = bearingDeg(lat1, lon1, lat2, lon2);
    const lb = (seg - 90 + 360) % 360;
    const rb = (seg + 90) % 360;
    if (left.length === 0) {
      left.push(offsetMeters(lat1, lon1, lb, halfWidthM));
      right.push(offsetMeters(lat1, lon1, rb, halfWidthM));
    }
    left.push(offsetMeters(lat2, lon2, lb, halfWidthM));
    right.push(offsetMeters(lat2, lon2, rb, halfWidthM));
  }
  if (left.length < 2) return [];
  const ring = [...left, ...right.reverse()];
  const first = ring[0];
  const last = ring[ring.length - 1];
  if (first[0] !== last[0] || first[1] !== last[1]) {
    ring.push([first[0], first[1]]);
  }
  return ring;
}

export function corridorsForApproaches(approaches) {
  const out = [];
  for (const a of approaches || []) {
    const ring = bufferApproachPath(a.coordinates);
    if (ring.length < 4) continue;
    out.push({
      radar_id: a.radar_id,
      approach_id: a.id,
      coordinates: ring,
      half_width_m: HALF_WIDTH_M,
    });
  }
  return out;
}

/**
 * Keep API corridors when valid; fill gaps from approaches so a road path
 * never falls back to a disc. Does not invent geometry without approaches.
 */
export function ensureDangerCorridors({
  approaches = [],
  danger_corridors = [],
} = {}) {
  const out = [];
  const covered = new Set();
  for (const c of danger_corridors || []) {
    if (!Array.isArray(c?.coordinates) || c.coordinates.length < 4) continue;
    out.push(c);
    if (c.radar_id != null && c.approach_id != null) {
      covered.add(`${c.radar_id}::${c.approach_id}`);
    }
  }
  for (const a of approaches || []) {
    const key = `${a.radar_id}::${a.id}`;
    if (covered.has(key)) continue;
    const ring = bufferApproachPath(a.coordinates);
    if (ring.length < 4) continue;
    out.push({
      radar_id: a.radar_id,
      approach_id: a.id,
      coordinates: ring,
      half_width_m: HALF_WIDTH_M,
    });
    covered.add(key);
  }
  return out;
}

/**
 * Pure GeoJSON danger-zone features for the map (corridors only — never discs).
 * @returns {{ dangerFeatures: object[], approachFeatures: object[], radarFeatures: object[] }}
 */
export function buildMapOverlayFeatures(data) {
  const corridors = ensureDangerCorridors(data);
  const colorByRadar = new Map();
  for (const r of data.radars || []) {
    colorByRadar.set(r.id, r?.category?.color || "#c62828");
  }

  const dangerFeatures = [];
  for (const c of corridors) {
    if (!c.coordinates || c.coordinates.length < 4) continue;
    const color = colorByRadar.get(c.radar_id) || "#c62828";
    dangerFeatures.push({
      type: "Feature",
      id: `dz:${c.radar_id}:${c.approach_id}`,
      geometry: { type: "Polygon", coordinates: [c.coordinates] },
      properties: {
        id: c.radar_id,
        approach_id: c.approach_id,
        kind: "corridor",
        half_width_m: c.half_width_m,
        category_color: color,
      },
    });
  }

  const radarFeatures = [];
  for (const r of data.radars || []) {
    const color = colorByRadar.get(r.id) || "#c62828";
    radarFeatures.push({
      type: "Feature",
      id: r.id,
      geometry: { type: "Point", coordinates: [r.lon, r.lat] },
      properties: {
        id: r.id,
        vma: r.vma,
        type: r.type,
        country: r.country,
        bidirectional: r.bidirectional,
        danger_radius_m: r.danger_radius_m,
        category_color: color,
        category_id: r.category?.id || "fixe",
      },
    });
  }

  const approachFeatures = [];
  const byRadar = new Map();
  for (const a of data.approaches || []) {
    if (!byRadar.has(a.radar_id)) byRadar.set(a.radar_id, []);
    byRadar.get(a.radar_id).push(a);
  }
  for (const [radarId, list] of byRadar) {
    const color = colorByRadar.get(radarId) || "#c62828";
    list.forEach((a, leg) => {
      if (!Array.isArray(a.coordinates) || a.coordinates.length < 2) return;
      approachFeatures.push({
        type: "Feature",
        id: `ap:${a.id}`,
        geometry: { type: "LineString", coordinates: a.coordinates },
        properties: {
          id: a.id,
          radar_id: radarId,
          leg,
          distance_m: a.distance_m,
          bearing: a.approach_bearing_deg,
          name: a.name || a.ref || "",
          category_color: color,
        },
      });
    });
  }

  return { dangerFeatures, approachFeatures, radarFeatures, corridors };
}
