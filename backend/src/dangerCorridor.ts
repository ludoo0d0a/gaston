/**
 * Buffer an approach LineString into a closed corridor polygon (lon/lat rings).
 * Mirrors website/radar-map/lib/dangerCorridor.js and shared
 * RadarRoadCorridorCalculator (± halfWidth meters) with mitered joins.
 */

const EARTH_M = 6_371_000;
const HALF_WIDTH_M = 35;
/** Cap miter length as a multiple of half-width (bevel beyond this). */
const MITER_LIMIT = 2.5;

function toRad(d: number): number {
  return (d * Math.PI) / 180;
}

function toDeg(r: number): number {
  return (r * 180) / Math.PI;
}

function bearingDeg(
  lat1: number,
  lon1: number,
  lat2: number,
  lon2: number,
): number {
  const φ1 = toRad(lat1);
  const φ2 = toRad(lat2);
  const Δλ = toRad(lon2 - lon1);
  const y = Math.sin(Δλ) * Math.cos(φ2);
  const x =
    Math.cos(φ1) * Math.sin(φ2) - Math.sin(φ1) * Math.cos(φ2) * Math.cos(Δλ);
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

function offsetMeters(
  lat: number,
  lon: number,
  bearing: number,
  distanceM: number,
): [number, number] {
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
  return [toDeg(λ2), toDeg(φ2)]; // lon, lat
}

function leftBearing(segBearing: number): number {
  return (segBearing - 90 + 360) % 360;
}

function rightBearing(segBearing: number): number {
  return (segBearing + 90) % 360;
}

function bearingToEn(bearing: number): [number, number] {
  const θ = toRad(bearing);
  return [Math.sin(θ), Math.cos(θ)];
}

function cleanPath(pathLonLat: number[][]): number[][] {
  const out: number[][] = [];
  for (const p of pathLonLat) {
    if (!Array.isArray(p) || p.length < 2) continue;
    const [lon, lat] = p;
    if (![lon, lat].every((n) => Number.isFinite(n))) continue;
    const prev = out[out.length - 1];
    if (prev && prev[0] === lon && prev[1] === lat) continue;
    out.push([lon, lat]);
  }
  return out;
}

function offsetVertex(
  lon: number,
  lat: number,
  inBearing: number,
  outBearing: number,
  side: "left" | "right",
  halfWidthM: number,
): [number, number] {
  const inN = side === "left" ? leftBearing(inBearing) : rightBearing(inBearing);
  const outN =
    side === "left" ? leftBearing(outBearing) : rightBearing(outBearing);
  const [ex1, ny1] = bearingToEn(inN);
  const [ex2, ny2] = bearingToEn(outN);
  let sx = ex1 + ex2;
  let sy = ny1 + ny2;
  const len = Math.hypot(sx, sy);
  if (len < 1e-9) {
    return offsetMeters(lat, lon, outN, halfWidthM);
  }
  sx /= len;
  sy /= len;
  const cosHalf = Math.max(1e-6, Math.min(1, sx * ex1 + sy * ny1));
  const miterLen = halfWidthM / cosHalf;
  if (miterLen > halfWidthM * MITER_LIMIT) {
    return offsetMeters(lat, lon, outN, halfWidthM);
  }
  const miterBearing = (toDeg(Math.atan2(sx, sy)) + 360) % 360;
  return offsetMeters(lat, lon, miterBearing, miterLen);
}

/** Path as [lon, lat][] ordered toward the radar → closed ring [lon, lat][]. */
export function bufferApproachPath(
  pathLonLat: number[][],
  halfWidthM: number = HALF_WIDTH_M,
): number[][] {
  const path = cleanPath(pathLonLat);
  if (path.length < 2) return [];

  const segs: number[] = [];
  for (let i = 0; i < path.length - 1; i++) {
    const [lon1, lat1] = path[i];
    const [lon2, lat2] = path[i + 1];
    segs.push(bearingDeg(lat1, lon1, lat2, lon2));
  }

  const left: number[][] = [];
  const right: number[][] = [];
  for (let i = 0; i < path.length; i++) {
    const [lon, lat] = path[i];
    const inB = i === 0 ? null : segs[i - 1];
    const outB = i === path.length - 1 ? null : segs[i];
    if (inB == null) {
      left.push(offsetMeters(lat, lon, leftBearing(outB!), halfWidthM));
      right.push(offsetMeters(lat, lon, rightBearing(outB!), halfWidthM));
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

export type DangerCorridor = {
  radar_id: string;
  approach_id: string;
  /** Closed polygon ring, GeoJSON order [lon, lat]. */
  coordinates: number[][];
  half_width_m: number;
};

export function corridorsForApproaches(
  approaches: Array<{
    id: string;
    radar_id: string;
    coordinates: number[][];
  }>,
): DangerCorridor[] {
  const out: DangerCorridor[] = [];
  for (const a of approaches) {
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
