import { haversineKm } from "./geo";

/** Hard cap for the public map API (Free D1 + UX). */
export const PUBLIC_MAP_RADAR_LIMIT = 200;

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
