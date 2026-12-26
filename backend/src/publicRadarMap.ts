/**
 * Read-only radar map payload for the public web front-end.
 * Joins zones (all props + provenance) with radar_approaches.
 * Viewport queries use geohash cells; results capped at 200 closest to center.
 */
import { corridorsForApproaches, type DangerCorridor } from "./dangerCorridor";
import { bboxAround } from "./geo";
import { cellsForBbox } from "./geohash";
import {
  PUBLIC_MAP_APPROACH_FETCH_CAP,
  PUBLIC_MAP_MAX_RADIUS_KM,
  PUBLIC_MAP_RADAR_LIMIT,
  PUBLIC_MAP_READ_BUDGET,
  PUBLIC_MAP_ZONE_FETCH_CAP,
  selectClosestRadars,
} from "./publicMapSelect";
import { dangerRadiusMForVma } from "./webMapAuth";
import {
  categoryLegend,
  formatAddressLine,
  parseAddress,
  radarCategory,
  type RadarAddress,
  type RadarCategory,
} from "./radarCategory";
import {
  applyOverrideToRadarFields,
  loadOverridesForRadarIds,
  type RadarOverride,
} from "./radarOverrides";

export { dangerRadiusMForVma, requireWebMapAccess } from "./webMapAuth";
export {
  PUBLIC_MAP_APPROACH_FETCH_CAP,
  PUBLIC_MAP_MAX_RADIUS_KM,
  PUBLIC_MAP_RADAR_LIMIT,
  PUBLIC_MAP_READ_BUDGET,
  PUBLIC_MAP_ZONE_FETCH_CAP,
  selectClosestRadars,
} from "./publicMapSelect";

export type PublicRadarMapResponse = {
  radars: Array<{
    id: string;
    lat: number;
    lon: number;
    distance_km: number;
    vma: number | null;
    kind: string | null;
    type: string | null;
    country: string | null;
    source: string | null;
    danger_radius_m: number;
    bidirectional: boolean;
    /** Full zone props (data.gouv / PCH fields, provenance, …). */
    props: Record<string, unknown>;
    provenance: unknown[];
    approach_count: number;
    address: RadarAddress | null;
    address_label: string | null;
    category: RadarCategory;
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
    coordinates: Array<[number, number]>;
    dataset_version: string | null;
    attribution: string;
    updated_at: string;
    provenance: unknown[];
  }>;
  danger_corridors: DangerCorridor[];
  meta: {
    count_radars: number;
    count_approaches: number;
    limit: number;
    limited: boolean;
    total_candidates: number;
    query: Record<string, unknown>;
    attribution: string[];
    auth: "public" | "web_key";
    danger_zone_note: string;
    category_legend: RadarCategory[];
    /** Estimated D1 rows examined for this request (zones + approaches + overrides). */
    d1_rows_read_estimate?: number;
    /** Alias of d1_rows_read_estimate — CI budget asserts on this. */
    rows_read?: number;
    d1_read_budget?: number;
    /** Bumped on ingest / overrides — used by Cache API + browser IDB keys. */
    dataset_version?: string;
    note?: string;
  };
};

type ZoneRow = {
  id: string;
  source: string;
  kind: string;
  lat: number;
  lon: number;
  vma: number | null;
  props_json: string;
  updated_at: string;
};

type ApproachRow = {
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
  radar_lat: number;
  radar_lon: number;
  dataset_version: string | null;
  attribution: string;
  updated_at: string;
  provenance_json: string | null;
};

export type RadarMapQuery = {
  lat: number;
  lon: number;
  radiusKm: number;
  minLat?: number;
  maxLat?: number;
  minLon?: number;
  maxLon?: number;
  provider: string | null;
  limit: number;
};

function parseProps(raw: string): Record<string, unknown> {
  try {
    const v = JSON.parse(raw) as unknown;
    return v && typeof v === "object" && !Array.isArray(v)
      ? (v as Record<string, unknown>)
      : {};
  } catch {
    return {};
  }
}

function parseProvenance(raw: string | null | undefined): unknown[] {
  if (!raw) return [];
  try {
    const v = JSON.parse(raw) as unknown;
    return Array.isArray(v) ? v : [];
  } catch {
    return [];
  }
}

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

function intersectBoxes(
  a: { minLat: number; maxLat: number; minLon: number; maxLon: number },
  b: { minLat: number; maxLat: number; minLon: number; maxLon: number },
) {
  return {
    minLat: Math.max(a.minLat, b.minLat),
    maxLat: Math.min(a.maxLat, b.maxLat),
    minLon: Math.max(a.minLon, b.minLon),
    maxLon: Math.min(a.maxLon, b.maxLon),
  };
}

/** Viewport box, clamped to PUBLIC_MAP_MAX_RADIUS_KM around the query center. */
function queryBox(q: RadarMapQuery) {
  const cap = bboxAround(q.lat, q.lon, PUBLIC_MAP_MAX_RADIUS_KM);
  if (
    q.minLat != null &&
    q.maxLat != null &&
    q.minLon != null &&
    q.maxLon != null &&
    Number.isFinite(q.minLat) &&
    Number.isFinite(q.maxLat) &&
    Number.isFinite(q.minLon) &&
    Number.isFinite(q.maxLon)
  ) {
    return intersectBoxes(
      {
        minLat: q.minLat,
        maxLat: q.maxLat,
        minLon: q.minLon,
        maxLon: q.maxLon,
      },
      cap,
    );
  }
  const requestedRadius = Math.min(
    PUBLIC_MAP_MAX_RADIUS_KM,
    Math.max(0.1, q.radiusKm || 15),
  );
  return bboxAround(q.lat, q.lon, requestedRadius);
}

function inBox(
  lat: number,
  lon: number,
  box: { minLat: number; maxLat: number; minLon: number; maxLon: number },
) {
  return (
    lat >= box.minLat &&
    lat <= box.maxLat &&
    lon >= box.minLon &&
    lon <= box.maxLon
  );
}

async function loadZonesInBox(
  env: Env,
  box: { minLat: number; maxLat: number; minLon: number; maxLon: number },
  centerLat: number,
  centerLon: number,
): Promise<ZoneRow[]> {
  const allCells = cellsForBbox(
    box.minLat,
    box.maxLat,
    box.minLon,
    box.maxLon,
    5,
  );
  const cap = PUBLIC_MAP_ZONE_FETCH_CAP;
  // Always prefer idx_zones_cell. Chunk IN-lists (≤80) so large viewports never
  // fall into lat-range + ORDER BY (that sorts every match before LIMIT — D1
  // bills rows scanned, not rows returned).
  if (allCells.length > 0) {
    try {
      const byId = new Map<string, ZoneRow>();
      const chunkSize = 80;
      for (let i = 0; i < allCells.length && byId.size < cap; i += chunkSize) {
        const chunk = allCells.slice(i, i + chunkSize);
        const placeholders = chunk.map(() => "?").join(", ");
        const remain = cap - byId.size;
        const result = await env.DB.prepare(
          `
          SELECT id, source, kind, lat, lon, vma, props_json, updated_at
          FROM zones
          WHERE cell IN (${placeholders})
          LIMIT ?
        `,
        )
          .bind(...chunk, remain)
          .all<ZoneRow>();
        for (const r of result.results ?? []) {
          if (inBox(r.lat, r.lon, box)) byId.set(r.id, r);
        }
      }
      if (byId.size > 0) return [...byId.values()];
    } catch {
      /* cell column may be missing on an old DB — fall through */
    }
  }
  // Indexed lat/lon range ONLY — no ORDER BY (sort in memory via selectClosestRadars).
  // EXPLAIN: SEARCH idx_zones_lat_lon; LIMIT can stop early without a temp B-tree.
  void centerLat;
  void centerLon;
  const result = await env.DB.prepare(
    `
    SELECT id, source, kind, lat, lon, vma, props_json, updated_at
    FROM zones
    WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?
    LIMIT ?
  `,
  )
    .bind(box.minLat, box.maxLat, box.minLon, box.maxLon, cap)
    .all<ZoneRow>();
  return result.results ?? [];
}

const APPROACH_SELECT = `
    id, radar_id, provider, provider_feature_id, road_class, name, ref,
    maxspeed, oneway, direction, approach_bearing_deg, distance_m, geom_json,
    radar_lat, radar_lon, dataset_version, attribution, updated_at,
    provenance_json`;
const APPROACH_SELECT_NO_PROV = APPROACH_SELECT.replace(
  ",\n    provenance_json",
  "",
);

/** Load approaches only for selected radar ids (idx_radar_approaches_radar). */
async function loadApproachesForRadarIds(
  env: Env,
  radarIds: string[],
  provider: string | null,
): Promise<ApproachRow[]> {
  if (!radarIds.length) return [];
  const out: ApproachRow[] = [];
  const chunkSize = 80;
  for (let i = 0; i < radarIds.length; i += chunkSize) {
    if (out.length >= PUBLIC_MAP_APPROACH_FETCH_CAP) break;
    const chunk = radarIds.slice(i, i + chunkSize);
    const placeholders = chunk.map(() => "?").join(", ");
    const params: unknown[] = [...chunk];
    let sql = `
      SELECT ${APPROACH_SELECT}
      FROM radar_approaches
      WHERE radar_id IN (${placeholders})
    `;
    if (provider) {
      sql += ` AND provider = ?`;
      params.push(provider);
    }
    const remain = PUBLIC_MAP_APPROACH_FETCH_CAP - out.length;
    sql += ` LIMIT ?`;
    params.push(remain);
    try {
      const result = await env.DB.prepare(sql)
        .bind(...params)
        .all<ApproachRow>();
      out.push(...(result.results ?? []));
    } catch {
      try {
        sql = sql.replace(APPROACH_SELECT, APPROACH_SELECT_NO_PROV);
        const result = await env.DB.prepare(sql)
          .bind(...params)
          .all<ApproachRow>();
        out.push(...(result.results ?? []));
      } catch {
        /* skip chunk */
      }
    }
  }
  return out;
}

export async function searchPublicRadarMap(
  env: Env,
  query: RadarMapQuery,
): Promise<PublicRadarMapResponse> {
  const box = queryBox(query);
  const limit = Math.min(
    PUBLIC_MAP_RADAR_LIMIT,
    Math.max(1, query.limit || PUBLIC_MAP_RADAR_LIMIT),
  );

  // 1) Indexed bbox/cell zone fetch (capped) → 2) overrides for those ids →
  // 3) closest-N → 4) approaches only for selected radar_ids.
  const zoneRows = await loadZonesInBox(env, box, query.lat, query.lon);
  const overrides = await loadOverridesForRadarIds(
    env,
    zoneRows.map((z) => z.id),
  );

  const candidates = zoneRows.filter((z) => {
    const o = overrides.get(z.id);
    return !(o && o.disabled);
  });
  const { selected, limited, total } = selectClosestRadars(
    candidates,
    query.lat,
    query.lon,
    limit,
  );
  const selectedIds = new Set(selected.map((r) => r.id));
  const approachRows = await loadApproachesForRadarIds(
    env,
    [...selectedIds],
    query.provider,
  );

  const approachesByRadar = new Map<string, ApproachRow[]>();
  for (const a of approachRows) {
    if (!selectedIds.has(a.radar_id)) continue;
    if (!approachesByRadar.has(a.radar_id)) approachesByRadar.set(a.radar_id, []);
    approachesByRadar.get(a.radar_id)!.push(a);
  }

  const d1RowsReadEstimate =
    zoneRows.length + approachRows.length + overrides.size;

  const attributions = new Set<string>();
  const approaches: PublicRadarMapResponse["approaches"] = [];
  for (const a of approachRows) {
    if (!selectedIds.has(a.radar_id)) continue;
    const coordinates = parseGeom(a.geom_json);
    if (coordinates.length < 2) continue;
    const provenance = parseProvenance(a.provenance_json);
    approaches.push({
      id: a.id,
      radar_id: a.radar_id,
      provider: a.provider,
      provider_feature_id: a.provider_feature_id,
      road_class: a.road_class,
      name: a.name,
      ref: a.ref,
      maxspeed: a.maxspeed,
      oneway: a.oneway,
      direction: a.direction,
      approach_bearing_deg: a.approach_bearing_deg,
      distance_m: a.distance_m,
      coordinates,
      dataset_version: a.dataset_version,
      attribution: a.attribution,
      updated_at: a.updated_at,
      provenance,
    });
    if (a.attribution) attributions.add(a.attribution);
  }

  const radars = selected.flatMap((z) => {
    const baseProps = parseProps(z.props_json);
    const baseProvenance = Array.isArray(baseProps.provenance)
      ? (baseProps.provenance as unknown[])
      : [];
    let type = typeof baseProps.type === "string" ? baseProps.type : null;
    let bidirectional =
      baseProps.bidirectional === true || baseProps.bidirectional === "true";
    const radarApproaches = approachesByRadar.get(z.id) || [];
    const approachCount = radarApproaches.length;
    if (approachCount >= 2) bidirectional = true;

    const override: RadarOverride | undefined = overrides.get(z.id);
    const applied = applyOverrideToRadarFields({
      id: z.id,
      bidirectional,
      props: baseProps,
      provenance: baseProvenance,
      override,
    });
    if (applied.drop) return [];
    bidirectional = applied.bidirectional;
    const props = applied.props;
    const provenance = applied.provenance;

    // Prefer zone VMA; if missing, take maxspeed from snapped road approaches.
    const roadMaxspeeds = radarApproaches
      .map((a) => a.maxspeed)
      .filter((v): v is number => v != null && Number.isFinite(v));
    const vmaFromRoad =
      roadMaxspeeds.length > 0 ? Math.max(...roadMaxspeeds) : null;
    const vma = z.vma ?? vmaFromRoad;
    const country =
      typeof props.country === "string"
        ? props.country
        : String(z.id).startsWith("lu_")
          ? "LU"
          : String(z.id).startsWith("fr_")
            ? "FR"
            : null;
    const roadClass =
      radarApproaches.find((a) => a.road_class)?.road_class ?? null;
    const category = radarCategory({
      type: type || (typeof props.type_de_radar === "string" ? props.type_de_radar : null),
      vma,
      roadClass,
      country,
      source: z.source,
    });
    const address = parseAddress(props);
    return [
      {
        id: z.id,
        lat: z.lat,
        lon: z.lon,
        distance_km: z.distance_km,
        vma,
        kind: z.kind,
        type,
        country,
        source: z.source,
        danger_radius_m: dangerRadiusMForVma(vma),
        bidirectional,
        props,
        provenance,
        approach_count: approachCount,
        address,
        address_label: formatAddressLine(address),
        category,
      },
    ];
  });

  const danger_corridors = corridorsForApproaches(approaches);

  return {
    radars,
    approaches,
    danger_corridors,
    meta: {
      count_radars: radars.length,
      count_approaches: approaches.length,
      limit,
      limited,
      total_candidates: total,
      query: {
        lat: query.lat,
        lon: query.lon,
        radius_km: query.radiusKm,
        min_lat: box.minLat,
        max_lat: box.maxLat,
        min_lon: box.minLon,
        max_lon: box.maxLon,
        provider: query.provider,
        limit,
      },
      attribution: [...attributions],
      auth: env.WEB_MAP_API_KEY ? "web_key" : "access_jwt",
      danger_zone_note:
        "danger zone = road corridor along approaches (length from VMA class); not a disc",
      category_legend: categoryLegend(),
      d1_rows_read_estimate: d1RowsReadEstimate,
      rows_read: d1RowsReadEstimate,
      d1_read_budget: PUBLIC_MAP_READ_BUDGET,
      note: limited
        ? `Résultats limités à ${limit} radars les plus proches du centre — zoomez pour tout voir`
        : radars.length === 0
          ? "empty — run Radars seed France / Luxembourg + radar-approaches-*"
          : d1RowsReadEstimate > PUBLIC_MAP_READ_BUDGET
            ? `d1_rows_read_estimate ${d1RowsReadEstimate} exceeded budget ${PUBLIC_MAP_READ_BUDGET}`
            : undefined,
    },
  };
}
