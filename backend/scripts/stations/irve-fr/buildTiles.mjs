/**
 * Build geohash IRVE France tiles from aggregated station records.
 * Pure file output — no D1.
 */
import { mkdirSync, writeFileSync, readFileSync, existsSync } from "node:fs";
import { join } from "node:path";
import {
  TILE_PRECISION,
  TILE_SPLIT_PRECISION,
  MAX_STATIONS_PER_TILE,
  CELL_KEY_SCHEME_STABLE,
  assignStationsToCells,
  hashTilePayload,
  buildEmptyManifest,
} from "./tileScheme.mjs";

function normalizeStation(s) {
  return {
    id: String(s.id),
    stationId: s.stationId ?? null,
    name: s.name || "Station IRVE",
    operator: s.operator ?? null,
    brand: s.brand ?? null,
    address: s.address ?? null,
    lat: Number(s.lat),
    lon: Number(s.lon),
    powerKwMax: s.powerKwMax ?? null,
    powerTiers: Array.isArray(s.powerTiers) ? s.powerTiers : [],
    connectors: Array.isArray(s.connectors) ? s.connectors : [],
    chargePointCount: Number(s.chargePointCount) || 0,
    pdcIds: Array.isArray(s.pdcIds) ? s.pdcIds : [],
    isOnHighway: Boolean(s.isOnHighway),
    source: s.source || "qualicharge",
    provenance: Array.isArray(s.provenance) ? s.provenance : [],
    updatedAt: s.updatedAt || new Date().toISOString(),
  };
}

/**
 * @param {{
 *   stations: object[],
 *   version?: string,
 *   outDir: string,
 *   previousManifest?: object | null,
 *   githubRunUrl?: string | null,
 *   chargePointCount?: number,
 * }} opts
 */
export function buildIrveFrTiles(opts) {
  const version = opts.version || `${Date.now().toString(36)}-irve-fr`;
  const generatedAt = new Date().toISOString();
  const githubRunUrl = opts.githubRunUrl || process.env.GITHUB_RUN_URL || null;

  const stations = (opts.stations || [])
    .map(normalizeStation)
    .filter((s) => Number.isFinite(s.lat) && Number.isFinite(s.lon));

  const chargePointCount =
    opts.chargePointCount ??
    stations.reduce((n, s) => n + (s.chargePointCount || 0), 0);

  const { cells, splitOf } = assignStationsToCells(stations);
  const outDir = opts.outDir;
  const cellsDir = join(outDir, "cells");
  mkdirSync(cellsDir, { recursive: true });

  const tileEntries = [];
  for (const [cell, list] of [...cells.entries()].sort((a, b) =>
    a[0].localeCompare(b[0]),
  )) {
    const precision =
      cell.length >= TILE_SPLIT_PRECISION ? TILE_SPLIT_PRECISION : TILE_PRECISION;
    const payload = {
      cell,
      precision,
      stations: list,
      meta: {
        count_stations: list.length,
        max_stations_per_tile: MAX_STATIONS_PER_TILE,
        dataset_version: version,
        source: "file-tiles",
      },
    };
    const hash = hashTilePayload(payload);
    payload.hash = hash;
    writeFileSync(join(cellsDir, `${cell}.json`), JSON.stringify(payload), "utf8");
    tileEntries.push({
      cell,
      precision,
      hash,
      station_count: list.length,
      charge_point_count: list.reduce((n, s) => n + (s.chargePointCount || 0), 0),
      bytes: Buffer.byteLength(JSON.stringify(payload), "utf8"),
    });
  }

  const split = {};
  for (const [parent, kids] of splitOf) split[parent] = kids;

  const previousVersion =
    opts.previousManifest?.version &&
    opts.previousManifest.version !== version
      ? opts.previousManifest.version
      : null;

  const manifest = {
    ...buildEmptyManifest(version, { generatedAt }),
    cell_key_scheme: CELL_KEY_SCHEME_STABLE,
    previous_version: previousVersion,
    counts: {
      stations: stations.length,
      charge_points: chargePointCount,
      tiles: tileEntries.length,
    },
    tiles: tileEntries,
    split,
    github_run_url: githubRunUrl,
  };

  writeFileSync(
    join(outDir, "manifest.json"),
    JSON.stringify(manifest, null, 2),
    "utf8",
  );
  return {
    version,
    manifest,
    outDir,
    tileCount: tileEntries.length,
    stationCount: stations.length,
    chargePointCount,
  };
}

export function readManifest(path) {
  if (!existsSync(path)) return null;
  return JSON.parse(readFileSync(path, "utf8"));
}
