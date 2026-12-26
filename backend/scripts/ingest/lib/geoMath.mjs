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

/** Initial bearing degrees from [lon,lat] A → B (0 = north). */
export function bearingDeg(lon1, lat1, lon2, lat2) {
  const toRad = (d) => (d * Math.PI) / 180;
  const φ1 = toRad(lat1);
  const φ2 = toRad(lat2);
  const Δλ = toRad(lon2 - lon1);
  const y = Math.sin(Δλ) * Math.cos(φ2);
  const x =
    Math.cos(φ1) * Math.sin(φ2) -
    Math.sin(φ1) * Math.cos(φ2) * Math.cos(Δλ);
  return ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
}

/**
 * Order polyline so the last vertex is closest to the radar, then keep only the
 * upstream stretch within maxMeters of the radar (from the tip).
 * Input/output: [lon, lat][].
 * Prefer {@link splitApproachesAtRadar} for roads that pass beside a mid-polyline radar.
 */
export function trimTowardRadar(coords, radarLat, radarLon, maxMeters) {
  if (!coords || coords.length < 2) return [];
  let pts = coords.map((c) => [Number(c[0]), Number(c[1])]);
  const dStart = haversineM(pts[0][1], pts[0][0], radarLat, radarLon);
  const dEnd = haversineM(pts[pts.length - 1][1], pts[pts.length - 1][0], radarLat, radarLon);
  if (dStart < dEnd) pts = pts.slice().reverse();

  const kept = [pts[pts.length - 1]];
  let traveled = 0;
  for (let i = pts.length - 2; i >= 0; i--) {
    const step = haversineM(pts[i + 1][1], pts[i + 1][0], pts[i][1], pts[i][0]);
    if (traveled + step > maxMeters && kept.length >= 2) break;
    traveled += step;
    kept.push(pts[i]);
    if (traveled >= maxMeters) break;
  }
  kept.reverse();
  return kept.length >= 2 ? kept : [];
}

/**
 * Nearest point on a [lon,lat] polyline to a radar (point-to-segment, local metres).
 * @returns {{ distM: number, lon: number, lat: number, segIdx: number, t: number }}
 */
export function nearestOnPolyline(coords, radarLat, radarLon) {
  let best = { distM: Infinity, lon: radarLon, lat: radarLat, segIdx: 0, t: 0 };
  if (!coords?.length) return best;
  if (coords.length === 1) {
    const c = coords[0];
    return {
      distM: haversineM(c[1], c[0], radarLat, radarLon),
      lon: Number(c[0]),
      lat: Number(c[1]),
      segIdx: 0,
      t: 0,
    };
  }
  // Equirectangular local frame centred on the radar — accurate within SNAP_M.
  const mx = 111320 * Math.cos((radarLat * Math.PI) / 180);
  const my = 111320;
  for (let i = 1; i < coords.length; i++) {
    const a = coords[i - 1];
    const b = coords[i];
    const ax = (Number(a[0]) - radarLon) * mx;
    const ay = (Number(a[1]) - radarLat) * my;
    const bx = (Number(b[0]) - radarLon) * mx;
    const by = (Number(b[1]) - radarLat) * my;
    const abx = bx - ax;
    const aby = by - ay;
    const ab2 = abx * abx + aby * aby;
    let t = ab2 > 0 ? (-ax * abx - ay * aby) / ab2 : 0;
    if (t < 0) t = 0;
    else if (t > 1) t = 1;
    const qx = ax + t * abx;
    const qy = ay + t * aby;
    const dist = Math.hypot(qx, qy);
    if (dist < best.distM) {
      best = {
        distM: dist,
        lon: radarLon + qx / mx,
        lat: radarLat + qy / my,
        segIdx: i - 1,
        t,
      };
    }
  }
  return best;
}

/**
 * Split a road polyline that passes near a radar into one or two inbound approaches.
 * Each approach is ordered toward the radar (last vertex ≈ snap on the nearest segment).
 *
 * @returns {{ coordinates: Array<[number,number]>, bearing_deg: number, distance_m: number }[]}
 */
export function splitApproachesAtRadar(coords, radarLat, radarLon, maxMeters) {
  if (!coords || coords.length < 2) return [];
  const pts = coords.map((c) => [Number(c[0]), Number(c[1])]);
  const nearest = nearestOnPolyline(pts, radarLat, radarLon);
  const snap = [nearest.lon, nearest.lat];

  // Rays from the snap along the polyline in both directions.
  const sideA = [snap];
  for (let i = nearest.segIdx; i >= 0; i--) {
    const p = pts[i];
    if (haversineM(p[1], p[0], snap[1], snap[0]) < 0.5) continue;
    sideA.push(p);
  }
  const sideB = [snap];
  for (let i = nearest.segIdx + 1; i < pts.length; i++) {
    const p = pts[i];
    if (haversineM(p[1], p[0], snap[1], snap[0]) < 0.5) continue;
    sideB.push(p);
  }

  const walkRay = (ray) => {
    if (!ray || ray.length < 2) return null;
    const kept = [ray[0]];
    let traveled = 0;
    for (let i = 1; i < ray.length; i++) {
      const step = haversineM(
        kept[kept.length - 1][1],
        kept[kept.length - 1][0],
        ray[i][1],
        ray[i][0],
      );
      if (traveled + step > maxMeters && kept.length >= 2) break;
      traveled += step;
      kept.push(ray[i]);
      if (traveled >= maxMeters) break;
    }
    if (kept.length < 2) return null;
    // kept[0]=snap tip, kept[last]=far — reverse so last is toward radar
    const ordered = kept.slice().reverse();
    const tip = ordered[ordered.length - 1];
    const far = ordered[0];
    const bearing = bearingDeg(far[0], far[1], tip[0], tip[1]);
    return {
      coordinates: ordered,
      bearing_deg: Math.round(bearing * 10) / 10,
      distance_m: Math.round(polylineLengthM(ordered)),
    };
  };

  const out = [];
  const a = walkRay(sideA);
  const b = walkRay(sideB);
  if (a) out.push(a);
  if (b) out.push(b);
  return out;
}

/** Path length / chord length (>1 means not a straight line). */
export function pathChordRatio(coords) {
  if (!coords || coords.length < 2) return 1;
  const path = polylineLengthM(coords);
  const chord = haversineM(
    coords[0][1],
    coords[0][0],
    coords[coords.length - 1][1],
    coords[coords.length - 1][0],
  );
  if (chord < 1) return path > 1 ? Infinity : 1;
  return path / chord;
}

/** Max absolute turn (degrees) between consecutive segment bearings. */
export function maxTurnDeg(coords) {
  if (!coords || coords.length < 3) return 0;
  const bearings = [];
  for (let i = 1; i < coords.length; i++) {
    bearings.push(
      bearingDeg(coords[i - 1][0], coords[i - 1][1], coords[i][0], coords[i][1]),
    );
  }
  let max = 0;
  for (let i = 1; i < bearings.length; i++) {
    let d = bearings[i] - bearings[i - 1];
    while (d > 180) d -= 360;
    while (d < -180) d += 360;
    max = Math.max(max, Math.abs(d));
  }
  return max;
}

/** Nearest distance (m) from radar to polyline (point-to-segment, not vertex-only). */
export function minDistToPolylineM(coords, radarLat, radarLon) {
  return nearestOnPolyline(coords, radarLat, radarLon).distM;
}

/** Smallest absolute bearing difference (0–180). */
export function bearingDeltaDeg(a, b) {
  let d = Math.abs(a - b) % 360;
  if (d > 180) d = 360 - d;
  return d;
}
