import { haversineKm } from "./geo";

/** Hard cap for the public map API (Free D1 + UX). */
export const PUBLIC_MAP_RADAR_LIMIT = 200;

/**
 * Per-request D1 row-read budget for `/v1/public/radar-map`.
 * Free plan ≈ 5M rows read/day — keep each map hit well under ~1.5k so
 * thousands of page views cannot exhaust the quota alone.
 */
export const PUBLIC_MAP_READ_BUDGET = 1500;

/** Max zone rows fetched before closest-N selection (indexed bbox / cell). */
export const PUBLIC_MAP_ZONE_FETCH_CAP = 600;

/**
 * Max approach rows fetched after selection (by radar_id IN …).
 * Dual-sens ≈ 2 legs; budget leaves headroom under PUBLIC_MAP_READ_BUDGET.
 */
export const PUBLIC_MAP_APPROACH_FETCH_CAP = 800;

/** Clamp viewport queries so a country-wide bbox cannot scan the full table. */
export const PUBLIC_MAP_MAX_RADIUS_KM = 50;

/** Pick up to `limit` radars closest to the viewport center. */
export function selectClosestRadars<T extends { lat: number; lon: number }>(
  items: T[],
  centerLat: number,
  centerLon: number,
  limit: number,
): { selected: Array<T & { distance_km: number }>; limited: boolean; total: number } {
  const ranked = items
    .map((item) => ({
      ...item,
      distance_km:
        Math.round(haversineKm(centerLat, centerLon, item.lat, item.lon) * 1000) /
        1000,
    }))
    .sort((a, b) => a.distance_km - b.distance_km);
  const capped = Math.min(PUBLIC_MAP_RADAR_LIMIT, Math.max(1, limit));
  return {
    selected: ranked.slice(0, capped),
    limited: ranked.length > capped,
    total: ranked.length,
  };
}
