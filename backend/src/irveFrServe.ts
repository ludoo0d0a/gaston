/**
 * Assemble French IRVE stations from R2 geohash tiles for a bbox (0 D1 reads).
 */
import { cellsForBbox } from "./geohash";
import {
  getIrveFrCellTile,
  getIrveFrTilesManifest,
  type IrveFrTilesManifest,
} from "./irveFrTiles";
import { IRVE_FR_TILE_PRECISION } from "./irveFrTileScheme";

type TileStation = {
  id: string;
  lat: number;
  lon: number;
  [key: string]: unknown;
};

type CellTile = {
  cell: string;
  stations?: TileStation[];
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

function inBbox(
  s: TileStation,
  minLat: number,
  maxLat: number,
  minLon: number,
  maxLon: number,
): boolean {
  return (
    s.lat >= minLat &&
    s.lat <= maxLat &&
    s.lon >= minLon &&
    s.lon <= maxLon
  );
}

export async function assembleIrveFrFromTiles(
  env: Env,
  opts: {
    minLat: number;
    maxLat: number;
    minLon: number;
    maxLon: number;
  },
): Promise<{
  body: Record<string, unknown>;
  version: string;
  cells: string[];
} | null> {
  const manifest = await getIrveFrTilesManifest(env);
  if (!manifest?.version) return null;

  const rawCells = cellsForBbox(
    opts.minLat,
    opts.maxLat,
    opts.minLon,
    opts.maxLon,
    IRVE_FR_TILE_PRECISION,
  ).slice(0, 80);

  const cells = expandCells(rawCells, manifest.split).slice(0, 120);
  const stations: TileStation[] = [];
  const seen = new Set<string>();
  let tileHits = 0;

  for (const cell of cells) {
    const tile = (await getIrveFrCellTile(env, cell)) as CellTile | null;
    if (!tile) continue;
    tileHits += 1;
    for (const s of tile.stations || []) {
      if (!s?.id || seen.has(s.id)) continue;
      if (!inBbox(s, opts.minLat, opts.maxLat, opts.minLon, opts.maxLon)) {
        continue;
      }
      seen.add(s.id);
      stations.push(s);
    }
  }

  return {
    body: {
      stations,
      meta: {
        count_stations: stations.length,
        query: {
          min_lat: opts.minLat,
          max_lat: opts.maxLat,
          min_lon: opts.minLon,
          max_lon: opts.maxLon,
        },
        attribution: ["QualiCharge / transport.data.gouv.fr"],
        auth: "app",
        d1_rows_read_estimate: 0,
        dataset_version: manifest.version,
        source: "r2-tiles",
        tile_cells: cells.length,
        tile_hits: tileHits,
      },
    },
    version: manifest.version,
    cells,
  };
}

export type { IrveFrTilesManifest };
