/**
 * Assemble public map / radar-roads payloads from R2 geohash tiles (0 D1 reads).
 */
import { corridorsForApproaches } from "./dangerCorridor";
import { cellsForBbox, encodeGeohash } from "./geohash";
import {
  PUBLIC_MAP_RADAR_LIMIT,
  selectClosestRadars,
} from "./publicMapSelect";
import { categoryLegend, radarCategory } from "./radarCategory";
import {
  getRadarCellTile,
  getRadarTilesManifest,
  type RadarTilesManifest,
} from "./r2Tiles";
import { TILE_PRECISION, TILE_SPLIT_PRECISION } from "./radarTileScheme";

type TileRadar = {
  id: string;
  lat: number;
  lon: number;
  bidirectional?: boolean;
  [key: string]: unknown;
};

type TileApproach = {
  id: string;
  radar_id: string;
  coordinates: number[][];
  [key: string]: unknown;
};

type CellTile = {
  cell: string;
  radars?: TileRadar[];
  approaches?: TileApproach[];
};

function expandCells(
  cells: string[],
  split: Record<string, string[]> | undefined,
): string[] {
  if (!split || !Object.keys(split).length) return cells;
  const out = new Set<string>();
  for (const c of cells) {
    const kids = split[c];
    if (kids?.length) for (const k of kids) out.add(k);
    else out.add(c);
  }
  return [...out];
}

export async function assembleFromTiles(
  env: Env,
  opts: {
    minLat: number;
    maxLat: number;
    minLon: number;
    maxLon: number;
    centerLat: number;
    centerLon: number;
    limit?: number;
    kind: "radar-map" | "radar-roads";
  },
): Promise<{
  body: Record<string, unknown>;
  version: string;
  cells: string[];
} | null> {
  const manifest = await getRadarTilesManifest(env);
  if (!manifest?.version) return null;

  const rawCells = cellsForBbox(
    opts.minLat,
    opts.maxLat,
    opts.minLon,
    opts.maxLon,
    TILE_PRECISION,
  ).slice(0, 80);

  const cells = expandCells(rawCells, manifest.split).slice(0, 120);
  const radars: TileRadar[] = [];
  const approaches: TileApproach[] = [];
  const seenRadar = new Set<string>();
  const seenApproach = new Set<string>();

  const fallbackVersions = [
    manifest.previous_version,
    // Last known good full publish before stable keys (Metz/Lux empty-map incident).
    "my58rlrd-tiles",
  ].filter((v): v is string => Boolean(v));

  const manifestCells = new Set((manifest.tiles || []).map((t) => t.cell));
  let tileHits = 0;
  let expectedMisses = 0;
  for (const cell of cells) {
    const tile = (await getRadarCellTile(
      env,
      manifest.version,
      cell,
      fallbackVersions,
    )) as CellTile | null;
    if (!tile) {
      if (manifestCells.has(cell)) expectedMisses += 1;
      continue;
    }
    tileHits += 1;
    for (const r of tile.radars || []) {
      if (!r?.id || seenRadar.has(r.id)) continue;
      seenRadar.add(r.id);
      radars.push(r);
    }
    for (const a of tile.approaches || []) {
      if (!a?.id || seenApproach.has(a.id)) continue;
      seenApproach.add(a.id);
      approaches.push(a);
    }
  }

  const limit = Math.min(
    PUBLIC_MAP_RADAR_LIMIT,
    Math.max(1, opts.limit ?? PUBLIC_MAP_RADAR_LIMIT),
  );
  const { selected, limited, total } = selectClosestRadars(
    radars,
    opts.centerLat,
    opts.centerLon,
    limit,
  );
  const selectedIds = new Set(selected.map((r) => r.id));
  const selectedApproaches = approaches.filter((a) =>
    selectedIds.has(a.radar_id),
  );
  const corridors = corridorsForApproaches(
    selectedApproaches.map((a) => ({
      id: a.id,
      radar_id: a.radar_id,
      coordinates: a.coordinates || [],
    })),
  );

  const enriched = selected.map((r) => {
    const cat =
      r.category ||
      radarCategory({
        type: (r.type as string) || null,
        vma: (r.vma as number) ?? null,
        country: (r.country as string) || null,
        source: (r.source as string) || null,
      });
    return {
      ...r,
      approach_count: selectedApproaches.filter((a) => a.radar_id === r.id)
        .length,
      category: cat,
    };
  });

  const body = {
    radars: enriched,
    approaches: selectedApproaches,
    danger_corridors: corridors,
    meta: {
      count_radars: enriched.length,
      count_approaches: selectedApproaches.length,
      limit,
      limited,
      total_candidates: total,
      query: {
        min_lat: opts.minLat,
        max_lat: opts.maxLat,
        min_lon: opts.minLon,
        max_lon: opts.maxLon,
      },
      attribution: ["© OpenStreetMap", "data.gouv / PCH"],
      auth: "public" as const,
      danger_zone_note: "Corridors from precomputed approaches",
      category_legend: categoryLegend(),
      d1_rows_read_estimate: 0,
      rows_read: 0,
      d1_read_budget: 0,
      dataset_version: manifest.version,
      source: "r2-tiles",
      tile_cells: cells.length,
      tile_hits: tileHits,
      tile_expected_misses: expectedMisses,
      cell_key_scheme: manifest.cell_key_scheme || null,
    },
  };

  // Manifest lists cells for this viewport but none loaded (classic hash-diff
  // orphan under a new `{version}/` prefix) — return null so callers do not
  // cache a silent empty "base vide" as a successful R2 payload.
  const expectedInView = cells.filter((c) => manifestCells.has(c)).length;
  if (
    expectedInView > 0 &&
    tileHits === 0 &&
    expectedMisses === expectedInView
  ) {
    return null;
  }

  return { body, version: manifest.version, cells };
}

export function cellForRadarPoint(lat: number, lon: number): string {
  return encodeGeohash(lat, lon, TILE_PRECISION);
}

export function childCellForRadarPoint(lat: number, lon: number): string {
  return encodeGeohash(lat, lon, TILE_SPLIT_PRECISION);
}

export type { RadarTilesManifest };
