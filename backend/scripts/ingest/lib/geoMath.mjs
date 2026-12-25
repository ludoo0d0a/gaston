/** Haversine distance in meters. */
export function haversineM(lat1, lon1, lat2, lon2) {
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(a)));
}

/** Cumulative length (m) along [lon,lat] polyline. */
export function polylineLengthM(coords) {
  let sum = 0;
  for (let i = 1; i < coords.length; i++) {
    sum += haversineM(coords[i - 1][1], coords[i - 1][0], coords[i][1], coords[i][0]);
  }
  return sum;
}

/**
 * Order polyline so the last vertex is closest to the radar, then keep only the
 * upstream stretch within maxMeters of the radar (from the tip).
 * Input/output: [lon, lat][].
 */
export function trimTowardRadar(coords, radarLat, radarLon, maxMeters) {
  if (!coords || coords.length < 2) return [];
  let pts = coords.map((c) => [Number(c[0]), Number(c[1])]);
  const dStart = haversineM(pts[0][1], pts[0][0], radarLat, radarLon);
  const dEnd = haversineM(pts[pts.length - 1][1], pts[pts.length - 1][0], radarLat, radarLon);
  if (dStart < dEnd) pts = pts.slice().reverse();

  // Walk from tip (closest to radar = last) upstream until maxMeters.
  const kept = [pts[pts.length - 1]];
  let traveled = 0;
  for (let i = pts.length - 2; i >= 0; i--) {
    const step = haversineM(pts[i + 1][1], pts[i + 1][0], pts[i][1], pts[i][0]);
    if (traveled + step > maxMeters && kept.length >= 2) break;
    traveled += step;
    kept.push(pts[i]);
    if (traveled >= maxMeters) break;
  }
  kept.reverse(); // first = furthest upstream, last = near radar
  return kept.length >= 2 ? kept : [];
}

/** Nearest vertex distance (m) from radar to polyline. */
export function minDistToPolylineM(coords, radarLat, radarLon) {
  let min = Infinity;
  for (const c of coords) {
    const d = haversineM(c[1], c[0], radarLat, radarLon);
    if (d < min) min = d;
  }
  return min;
}
