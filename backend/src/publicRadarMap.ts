/**
 * Read-only radar map payload for the public web front-end.
 * Joins zones (VMA, type) with radar_approaches. Does not use APP_API_KEY.
 */
import { bboxAround, haversineKm } from "./geo";
import { searchRadarRoads, type RadarRoadsResponse } from "./radarRoads";
import { dangerRadiusMForVma } from "./webMapAuth";

export { dangerRadiusMForVma, requireWebMapAccess } from "./webMapAuth";

export type PublicRadarMapResponse = {
  radars: Array<{
    id: string;
    lat: number;
    lon: number;
    distance_km: number;
    vma: number | null;
    kind: string | null;
    type: string | null;
    /** Danger-zone radius (m) from VMA class — mirrors app DangerZoneDistances. */
    danger_radius_m: number;
    bidirectional: boolean;
  }>;
  approaches: RadarRoadsResponse["approaches"];
  meta: RadarRoadsResponse["meta"] & {
    auth: "public" | "web_key";
    danger_zone_note: string;
  };
};

type ZoneRow = {
  id: string;
  kind: string;
  vma: number | null;
  props_json: string;
};

export async function searchPublicRadarMap(
  env: Env,
  lat: number,
  lon: number,
  radiusKm: number,
  provider: string | null,
  limit: number,
): Promise<PublicRadarMapResponse> {
  const roads = await searchRadarRoads(
    env,
    lat,
    lon,
    radiusKm,
    provider,
    limit,
  );

  const zoneById = await loadZonesNear(env, lat, lon, radiusKm);

  const radars = roads.radars.map((r) => {
    const zone = zoneById.get(r.id);
    let type: string | null = null;
    let bidirectional = false;
    if (zone) {
      try {
        const props = JSON.parse(zone.props_json) as Record<string, unknown>;
        if (typeof props.type === "string") type = props.type;
        if (props.bidirectional === true || props.bidirectional === "true") {
          bidirectional = true;
        }
      } catch {
        /* ignore */
      }
    }
    // Infer bidi from approach count when zone props lack the flag
    const approachCount = roads.approaches.filter(
      (a) => a.radar_id === r.id,
    ).length;
    if (approachCount >= 2) bidirectional = true;

    const vma = zone?.vma ?? null;
    return {
      id: r.id,
      lat: r.lat,
      lon: r.lon,
      distance_km: r.distance_km,
      vma,
      kind: zone?.kind ?? null,
      type,
      danger_radius_m: dangerRadiusMForVma(vma),
      bidirectional,
    };
  });

  return {
    radars,
    approaches: roads.approaches,
    meta: {
      ...roads.meta,
      auth: env.WEB_MAP_API_KEY ? "web_key" : "public",
      danger_zone_note:
        "danger_radius_m mirrors app ExtraUrban/Motorway/Urban corridor lengths from VMA",
    },
  };
}

async function loadZonesNear(
  env: Env,
  lat: number,
  lon: number,
  radiusKm: number,
): Promise<Map<string, ZoneRow>> {
  const box = bboxAround(lat, lon, radiusKm);
  const result = await env.DB.prepare(
    `
    SELECT id, kind, vma, props_json, lat, lon
    FROM zones
    WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?
    LIMIT 2000
  `,
  )
    .bind(box.minLat, box.maxLat, box.minLon, box.maxLon)
    .all<ZoneRow & { lat: number; lon: number }>();

  const map = new Map<string, ZoneRow>();
  for (const row of result.results ?? []) {
    if (haversineKm(lat, lon, row.lat, row.lon) > radiusKm) continue;
    map.set(row.id, row);
  }
  return map;
}
