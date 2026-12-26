import {
  bboxAround,
  haversineKm,
} from "./geo";
import { cellsForBbox } from "./geohash";

export type RadarApproachRow = {
  id: string;
  radar_id: string;
  provider: string;
  provider_feature_id: string;
  road_class: string | null;
  name: string | null;
  ref: string | null;
  maxspeed: number | null;
  oneway: number | null;
  direction: string;
  approach_bearing_deg: number | null;
  distance_m: number | null;
  geom_json: string;
  cell: string;
  radar_lat: number;
  radar_lon: number;
  dataset_version: string | null;
  attribution: string;
  updated_at: string;
};

export type RadarRoadsResponse = {
  radars: Array<{
    id: string;
    lat: number;
    lon: number;
    distance_km: number;
  }>;
  approaches: Array<{
    id: string;
    radar_id: string;
    provider: string;
    provider_feature_id: string;
    road_class: string | null;
    name: string | null;
    ref: string | null;
    maxspeed: number | null;
    oneway: number | null;
    direction: string;
    approach_bearing_deg: number | null;
    distance_m: number | null;
    /** [lon, lat] ordered toward the radar */
    coordinates: Array<[number, number]>;
    dataset_version: string | null;
    attribution: string;
    updated_at: string;
  }>;
  meta: {
    count_radars: number;
    count_approaches: number;
    query: {
      lat: number;
      lon: number;
      radius_km: number;
      provider: string | null;
      limit: number;
    };
    attribution: string[];
    /** Bumped on ingest / overrides — Cache API + app Room keys. */
    dataset_version?: string;
    note?: string;
  };
};

function parseGeom(json: string): Array<[number, number]> {
  try {
    const raw = JSON.parse(json) as unknown;
    if (!Array.isArray(raw)) return [];
    const out: Array<[number, number]> = [];
    for (const c of raw) {
      if (Array.isArray(c) && c.length >= 2) {
        const lon = Number(c[0]);
        const lat = Number(c[1]);
        if (Number.isFinite(lon) && Number.isFinite(lat)) out.push([lon, lat]);
      }
    }
    return out;
  } catch {
    return [];
  }
}

/**
 * Search precomputed upstream approaches by geohash cells covering the query bbox.
 * Avoids full-table scans on Free D1.
 */
export async function searchRadarRoads(
  env: Env,
  lat: number,
  lon: number,
  radiusKm: number,
  provider: string | null,
  limit: number,
): Promise<RadarRoadsResponse> {
  const box = bboxAround(lat, lon, radiusKm);
  const cells = cellsForBbox(
    box.minLat,
    box.maxLat,
    box.minLon,
    box.maxLon,
    5,
  );
  if (cells.length === 0) {
    return emptyResponse(lat, lon, radiusKm, provider, limit, "no cells");
  }

  // Cap IN list size (bbox + step rarely exceeds ~50 cells for radius ≤ 50 km).
  const cellList = cells.slice(0, 80);
  const placeholders = cellList.map(() => "?").join(", ");
  const params: unknown[] = [...cellList];
  let sql = `
    SELECT id, radar_id, provider, provider_feature_id, road_class, name, ref,
           maxspeed, oneway, direction, approach_bearing_deg, distance_m, geom_json, cell,
           radar_lat, radar_lon, dataset_version, attribution, updated_at
    FROM radar_approaches
    WHERE cell IN (${placeholders})
  `;
  if (provider) {
    sql += ` AND provider = ?`;
    params.push(provider);
  }
  // Cap scanned approach rows well under the Free read budget (indexed by cell).
  sql += ` LIMIT ?`;
  params.push(Math.min(800, Math.max(limit, Math.min(limit * 4, 800))));

  const result = await env.DB.prepare(sql)
    .bind(...params)
    .all<RadarApproachRow>();

  const radarMap = new Map<
    string,
    { id: string; lat: number; lon: number; distance_km: number }
  >();
  const approaches: RadarRoadsResponse["approaches"] = [];
  const attributions = new Set<string>();

  for (const row of result.results ?? []) {
    const dist = haversineKm(lat, lon, row.radar_lat, row.radar_lon);
    if (dist > radiusKm) continue;
    if (!radarMap.has(row.radar_id)) {
      radarMap.set(row.radar_id, {
        id: row.radar_id,
        lat: row.radar_lat,
        lon: row.radar_lon,
        distance_km: Math.round(dist * 1000) / 1000,
      });
    }
    if (approaches.length >= limit) continue;
    const coordinates = parseGeom(row.geom_json);
    if (coordinates.length < 2) continue;
    approaches.push({
      id: row.id,
      radar_id: row.radar_id,
      provider: row.provider,
      provider_feature_id: row.provider_feature_id,
      road_class: row.road_class,
      name: row.name,
      ref: row.ref,
      maxspeed: row.maxspeed,
      oneway: row.oneway,
      direction: row.direction,
      approach_bearing_deg: row.approach_bearing_deg,
      distance_m: row.distance_m,
      coordinates,
      dataset_version: row.dataset_version,
      attribution: row.attribution,
      updated_at: row.updated_at,
    });
    if (row.attribution) attributions.add(row.attribution);
  }

  const radars = [...radarMap.values()].sort(
    (a, b) => a.distance_km - b.distance_km,
  );

  return {
    radars,
    approaches,
    meta: {
      count_radars: radars.length,
      count_approaches: approaches.length,
      query: { lat, lon, radius_km: radiusKm, provider, limit },
      attribution: [...attributions],
      note:
        approaches.length === 0
          ? "empty — run radar-approaches-osm / radar-approaches-overture ingest"
          : undefined,
    },
  };
}

function emptyResponse(
  lat: number,
  lon: number,
  radiusKm: number,
  provider: string | null,
  limit: number,
  note: string,
): RadarRoadsResponse {
  return {
    radars: [],
    approaches: [],
    meta: {
      count_radars: 0,
      count_approaches: 0,
      query: { lat, lon, radius_km: radiusKm, provider, limit },
      attribution: [],
      note,
    },
  };
}
