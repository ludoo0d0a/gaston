/**
 * Buffer an approach LineString into a closed corridor polygon (lon/lat rings).
 * Mirrors shared RadarRoadCorridorCalculator.bufferPath (± halfWidth meters).
 */

const EARTH_M = 6_371_000;
const HALF_WIDTH_M = 35;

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

/** Path as [lon, lat][] ordered toward the radar → closed ring [lon, lat][]. */
export function bufferApproachPath(
  pathLonLat: number[][],
  halfWidthM: number = HALF_WIDTH_M,
): number[][] {
  if (pathLonLat.length < 2) return [];
  const left: number[][] = [];
  const right: number[][] = [];
  for (let i = 0; i < pathLonLat.length - 1; i++) {
    const [lon1, lat1] = pathLonLat[i];
    const [lon2, lat2] = pathLonLat[i + 1];
    // Skip degenerate segments (duplicate / non-finite) — they yield NaN bearings.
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
