/**
 * Buffer an approach LineString into a closed corridor polygon (lon/lat rings).
 * Mirrors backend/src/dangerCorridor.ts (±35 m) with mitered joins at vertices
 * so sharp bends do not produce spikes / self-overlaps.
 */

const EARTH_M = 6_371_000;
export const HALF_WIDTH_M = 35;
/** Cap miter length as a multiple of half-width (bevel beyond this). */
const MITER_LIMIT = 2.5;

function toRad(d) {
  return (d * Math.PI) / 180;
}

function toDeg(r) {
  return (r * 180) / Math.PI;
}

export function bearingDeg(lat1, lon1, lat2, lon2) {
  const φ1 = toRad(lat1);
  const φ2 = toRad(lat2);
  const Δλ = toRad(lon2 - lon1);
  const y = Math.sin(Δλ) * Math.cos(φ2);
  const x =
    Math.cos(φ1) * Math.sin(φ2) - Math.sin(φ1) * Math.cos(φ2) * Math.cos(Δλ);
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

export function offsetMeters(lat, lon, bearing, distanceM) {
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

export function haversineM(lon1, lat1, lon2, lat2) {
  const φ1 = toRad(lat1);
  const φ2 = toRad(lat2);
  const dφ = toRad(lat2 - lat1);
  const dλ = toRad(lon2 - lon1);
  const a =
    Math.sin(dφ / 2) ** 2 +
    Math.cos(φ1) * Math.cos(φ2) * Math.sin(dλ / 2) ** 2;
  return 2 * EARTH_M * Math.asin(Math.min(1, Math.sqrt(a)));
}

/** Drop consecutive duplicates / non-finite points. */
export function cleanPath(pathLonLat) {
  const out = [];
  for (const p of pathLonLat || []) {
    if (!Array.isArray(p) || p.length < 2) continue;
    const [lon, lat] = p;
    if (![lon, lat].every((n) => Number.isFinite(n))) continue;
    const prev = out[out.length - 1];
    if (prev && prev[0] === lon && prev[1] === lat) continue;
    out.push([lon, lat]);
  }
  return out;
}

function leftBearing(segBearing) {
  return (segBearing - 90 + 360) % 360;
}

function rightBearing(segBearing) {
  return (segBearing + 90) % 360;
}

/**
 * Unit vector in ENU (east, north) for a compass bearing.
 */
function bearingToEn(bearing) {
  const θ = toRad(bearing);
  return [Math.sin(θ), Math.cos(θ)];
}

/**
 * Offset a vertex with mitered join of incoming/outgoing segment normals.
 * Falls back to bevel when the miter would exceed MITER_LIMIT × halfWidth.
 */
function offsetVertex(lon, lat, inBearing, outBearing, side, halfWidthM) {
  const inN = side === "left" ? leftBearing(inBearing) : rightBearing(inBearing);
  const outN =
    side === "left" ? leftBearing(outBearing) : rightBearing(outBearing);
  if (inBearing == null) {
    return offsetMeters(lat, lon, outN, halfWidthM);
  }
  if (outBearing == null) {
    return offsetMeters(lat, lon, inN, halfWidthM);
  }
  const [ex1, ny1] = bearingToEn(inN);
  const [ex2, ny2] = bearingToEn(outN);
  let sx = ex1 + ex2;
  let sy = ny1 + ny2;
  const len = Math.hypot(sx, sy);
  if (len < 1e-9) {
    // ~180° fold — bevel using outgoing normal.
    return offsetMeters(lat, lon, outN, halfWidthM);
  }
  sx /= len;
  sy /= len;
  // cos(half-angle) ≈ dot(unit miter, unit normal)
  const cosHalf = Math.max(1e-6, Math.min(1, sx * ex1 + sy * ny1));
  const miterLen = halfWidthM / cosHalf;
  if (miterLen > halfWidthM * MITER_LIMIT) {
    return offsetMeters(lat, lon, outN, halfWidthM);
  }
  const miterBearing = (toDeg(Math.atan2(sx, sy)) + 360) % 360;
  return offsetMeters(lat, lon, miterBearing, miterLen);
}

/**
 * Path as [lon, lat][] ordered toward the radar → closed ring [lon, lat][].
 * Mitered joins keep the ribbon smooth at bends (no outer spikes).
 */
export function bufferApproachPath(pathLonLat, halfWidthM = HALF_WIDTH_M) {
  const path = cleanPath(pathLonLat);
  if (path.length < 2) return [];

  const segs = [];
  for (let i = 0; i < path.length - 1; i++) {
    const [lon1, lat1] = path[i];
    const [lon2, lat2] = path[i + 1];
    segs.push(bearingDeg(lat1, lon1, lat2, lon2));
  }

  const left = [];
  const right = [];
  for (let i = 0; i < path.length; i++) {
    const [lon, lat] = path[i];
    const inB = i === 0 ? null : segs[i - 1];
    const outB = i === path.length - 1 ? null : segs[i];
    if (inB == null) {
      left.push(offsetMeters(lat, lon, leftBearing(outB), halfWidthM));
      right.push(offsetMeters(lat, lon, rightBearing(outB), halfWidthM));
    } else if (outB == null) {
      left.push(offsetMeters(lat, lon, leftBearing(inB), halfWidthM));
      right.push(offsetMeters(lat, lon, rightBearing(inB), halfWidthM));
    } else {
      left.push(offsetVertex(lon, lat, inB, outB, "left", halfWidthM));
      right.push(offsetVertex(lon, lat, inB, outB, "right", halfWidthM));
    }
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

/**
 * Midpoints between left/right edges should stay near the source path
 * (corridor centre line ≈ approach). Returns max centreline drift in meters.
 */
export function maxCentrelineDriftM(pathLonLat, halfWidthM = HALF_WIDTH_M) {
  const path = cleanPath(pathLonLat);
  const ring = bufferApproachPath(path, halfWidthM);
  if (path.length < 2 || ring.length < 4) return Infinity;
  const leftCount = path.length;
  const left = ring.slice(0, leftCount);
  const right = ring.slice(leftCount, leftCount * 2).reverse();
  let max = 0;
  for (let i = 0; i < path.length; i++) {
    const midLon = (left[i][0] + right[i][0]) / 2;
    const midLat = (left[i][1] + right[i][1]) / 2;
    max = Math.max(
      max,
      haversineM(path[i][0], path[i][1], midLon, midLat),
    );
  }
  return max;
}

/**
 * True if any corridor vertex lies more than [tolM] past the radar tip
 * along the final approach bearing (opposite side of a one-way tip).
 */
export function extendsPastRadarTip(
  pathLonLat,
  halfWidthM = HALF_WIDTH_M,
  tolM = 5,
) {
  const path = cleanPath(pathLonLat);
  if (path.length < 2) return false;
  const tip = path[path.length - 1];
  const prev = path[path.length - 2];
  const along = bearingDeg(prev[1], prev[0], tip[1], tip[0]);
  const ring = bufferApproachPath(path, halfWidthM);
  for (const [lon, lat] of ring) {
    const dist = haversineM(tip[0], tip[1], lon, lat);
    if (dist <= halfWidthM + tolM) continue;
    const b = bearingDeg(tip[1], tip[0], lat, lon);
    const delta = Math.abs(((b - along + 540) % 360) - 180);
    // Within 60° of the forward (past-tip) direction and far from tip → overshoot.
    if (delta < 60 && dist > halfWidthM + tolM) return true;
  }
  return false;
}

/**
 * Detect obvious self-overlap / spike: consecutive edge points that reverse
 * more than ~150° relative to the path (outer spike at a bend).
 */
export function hasSharpJoinSpike(pathLonLat, halfWidthM = HALF_WIDTH_M) {
  const path = cleanPath(pathLonLat);
  const ring = bufferApproachPath(path, halfWidthM);
  if (path.length < 3 || ring.length < 6) return false;
  const leftCount = path.length;
  const left = ring.slice(0, leftCount);
  for (let i = 1; i < left.length - 1; i++) {
    const drift = haversineM(
      path[i][0],
      path[i][1],
      left[i][0],
      left[i][1],
    );
    // With miter limit 2.5, edge distance should stay ≤ ~2.5 × halfWidth.
    if (drift > halfWidthM * (MITER_LIMIT + 0.3)) return true;
  }
  return false;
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
