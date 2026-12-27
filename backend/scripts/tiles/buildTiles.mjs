/**
 * Build geohash radar tiles from in-memory radars + approaches (+ optional overrides).
 * Pure file output — no D1. Manifest includes per-country and per-region stats.
 */
import { mkdirSync, writeFileSync, readFileSync, existsSync } from "node:fs";
import { join } from "node:path";
import {
  TILE_PRECISION,
  TILE_SPLIT_PRECISION,
  assignRadarsToCells,
  hashTilePayload,
  buildEmptyManifest,
  CELL_KEY_SCHEME_STABLE,
  MAX_RADARS_PER_TILE,
} from "./tileScheme.mjs";
import {
  PIPELINE_REGIONS,
  regionForPoint,
  emptyRegionStats,
} from "./regions.mjs";

function applyOverride(radar, override) {
  if (!override) return radar;
  if (override.disabled === true || override.disabled === 1) return null;
  const next = { ...radar, props: { ...(radar.props || {}) } };
  if (override.bidirectional !== undefined && override.bidirectional !== null) {
    next.bidirectional = Boolean(override.bidirectional);
  }
  if (override.direction !== undefined && override.direction !== null) {
    next.props = { ...next.props, direction: String(override.direction) };
  }
  const prov = Array.isArray(next.provenance) ? [...next.provenance] : [];
  prov.push({
    provider: "manuel",
    external_id: override.radar_id || next.id,
    author: override.author || null,
    note: override.note ?? null,
    imported_at: override.updated_at || new Date().toISOString(),
  });
  next.provenance = prov;
  next.props.manual_override = {
    author: override.author || null,
    note: override.note ?? null,
    bidirectional: override.bidirectional ?? null,
    direction: override.direction ?? null,
  };
  next._has_override = true;
  return next;
}

function normalizeRadar(r) {
  return {
    id: String(r.id),
    lat: Number(r.lat),
    lon: Number(r.lon),
    vma: r.vma == null ? null : Number(r.vma),
    kind: r.kind || "speed_control",
    type: r.type || r.props?.type || null,
    country: r.country || r.props?.country || null,
    source: r.source || null,
    danger_radius_m: r.danger_radius_m ?? null,
    bidirectional: Boolean(r.bidirectional),
    props: r.props && typeof r.props === "object" ? r.props : {},
    provenance: Array.isArray(r.provenance) ? r.provenance : [],
    address: r.address || null,
    address_label: r.address_label || null,
    category: r.category || null,
  };
}

function normalizeApproach(a) {
  return {
    id: String(a.id),
    radar_id: String(a.radar_id),
    provider: a.provider || "osm",
    provider_feature_id: a.provider_feature_id || a.id,
    road_class: a.road_class ?? null,
    name: a.name ?? null,
    ref: a.ref ?? null,
    maxspeed: a.maxspeed ?? null,
    oneway: a.oneway ?? null,
    direction: a.direction || "toward",
    approach_bearing_deg: a.approach_bearing_deg ?? null,
    distance_m: a.distance_m ?? null,
    coordinates: a.coordinates || [],
    dataset_version: a.dataset_version ?? null,
    attribution: a.attribution || "© OpenStreetMap",
    updated_at: a.updated_at || new Date().toISOString(),
    provenance: Array.isArray(a.provenance) ? a.provenance : [],
  };
}

function hasAddress(r) {
  if (r.address_label && String(r.address_label).trim()) return true;
  const a = r.address;
  if (a && typeof a === "object") {
    return Boolean(a.city || a.street || a.postcode || a.housenumber);
  }
  const p = r.props || {};
  return Boolean(p.commune || p.city || p.adresse || p.address);
}

function inferCountry(r) {
  if (r.country) return String(r.country).toUpperCase();
  const id = String(r.id || "");
  if (id.startsWith("lu_") || id.startsWith("osm_node_")) return "LU";
  if (id.startsWith("fr_")) return "FR";
  return "?";
}

/**
 * @param {{
 *   radars: object[],
 *   approaches?: object[],
 *   overrides?: object[] | Map<string, object>,
 *   version?: string,
 *   outDir: string,
 *   status?: string,
 *   githubRunUrl?: string | null,
 *   previousManifest?: object | null,
 * }} opts
 */
export function buildRadarTiles(opts) {
  const version = opts.version || `${Date.now().toString(36)}-tiles`;
  const generatedAt = new Date().toISOString();
  const status = opts.status || "ok";
  const githubRunUrl = opts.githubRunUrl || process.env.GITHUB_RUN_URL || null;

  /** @type {Map<string, object>} */
  const overrideMap = new Map();
  if (opts.overrides instanceof Map) {
    for (const [k, v] of opts.overrides) overrideMap.set(k, v);
  } else if (Array.isArray(opts.overrides)) {
    for (const o of opts.overrides) {
      if (o?.radar_id) overrideMap.set(String(o.radar_id), o);
    }
  }

  const radars = [];
  for (const raw of opts.radars || []) {
    const base = normalizeRadar(raw);
    const applied = applyOverride(base, overrideMap.get(base.id));
    if (applied) radars.push(applied);
  }

  const approaches = (opts.approaches || []).map(normalizeApproach);
  const byRadarApproaches = new Map();
  for (const a of approaches) {
    if (!byRadarApproaches.has(a.radar_id)) byRadarApproaches.set(a.radar_id, []);
    byRadarApproaches.get(a.radar_id).push(a);
  }

  const { cells, splitOf } = assignRadarsToCells(radars);
  const outDir = opts.outDir;
  const cellsDir = join(outDir, "cells");
  mkdirSync(cellsDir, { recursive: true });

  /** @type {Map<string, ReturnType<typeof emptyRegionStats>>} */
  const regionStats = new Map();
  for (const r of PIPELINE_REGIONS) {
    regionStats.set(r.key, emptyRegionStats(r.key, r.country, "pending"));
  }

  const byCountry = {};
  let approachCount = 0;
  const tileEntries = [];

  for (const [cell, list] of [...cells.entries()].sort((a, b) =>
    a[0].localeCompare(b[0]),
  )) {
    const precision =
      cell.length >= TILE_SPLIT_PRECISION ? TILE_SPLIT_PRECISION : TILE_PRECISION;
    const cellApproaches = [];
    for (const r of list) {
      const legs = byRadarApproaches.get(r.id) || [];
      cellApproaches.push(...legs);
      const country = inferCountry(r);
      byCountry[country] = (byCountry[country] || 0) + 1;

      const regionKey =
        regionForPoint(r.lat, r.lon, r.id, country) || "unknown";
      if (!regionStats.has(regionKey)) {
        regionStats.set(
          regionKey,
          emptyRegionStats(regionKey, country, "pending"),
        );
      }
      const rs = regionStats.get(regionKey);
      rs.radars += 1;
      if (legs.length > 0) rs.with_approaches += 1;
      if (r.bidirectional) rs.double_sens += 1;
      else rs.single_sens += 1;
      if (r._has_override || overrideMap.has(r.id)) rs.overrides += 1;
      if (!hasAddress(r)) rs.missing_address += 1;
      rs.country = country;
      rs.last_computed_at = generatedAt;
      rs.status = status;
      rs.dataset_version = version;
      rs.github_run_url = githubRunUrl;
    }
    approachCount += cellApproaches.length;
    const payload = {
      cell,
      precision,
      radars: list.map(({ _has_override, ...rest }) => rest),
      approaches: cellApproaches,
      danger_corridors: [],
      meta: {
        count_radars: list.length,
        count_approaches: cellApproaches.length,
        max_radars_per_tile: MAX_RADARS_PER_TILE,
        dataset_version: version,
        d1_rows_read: 0,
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
      radar_count: list.length,
      approach_count: cellApproaches.length,
      bytes: Buffer.byteLength(JSON.stringify(payload), "utf8"),
    });
  }

  // Carry forward previous region status when this build didn't touch a region.
  const prevRegions = opts.previousManifest?.regions || [];
  for (const prev of prevRegions) {
    const cur = regionStats.get(prev.region);
    if (!cur) {
      regionStats.set(prev.region, { ...prev });
      continue;
    }
    if (cur.radars === 0 && prev.radars > 0) {
      regionStats.set(prev.region, {
        ...prev,
        status: prev.status === "ok" ? "stale" : prev.status,
      });
    }
  }

  for (const rs of regionStats.values()) {
    rs.coverage_pct =
      rs.radars === 0
        ? 0
        : Math.round((1000 * rs.with_approaches) / rs.radars) / 10;
  }

  const regions = [...regionStats.values()].sort((a, b) =>
    a.region.localeCompare(b.region),
  );

  /** Roll up country stats from regions. */
  const countries = {};
  for (const rs of regions) {
    const code = rs.country || "?";
    if (!countries[code]) {
      countries[code] = {
        country: code,
        radars: 0,
        with_approaches: 0,
        coverage_pct: 0,
        single_sens: 0,
        double_sens: 0,
        overrides: 0,
        missing_address: 0,
        regions: 0,
        last_computed_at: null,
        status: "pending",
        dataset_version: version,
      };
    }
    const c = countries[code];
    c.radars += rs.radars;
    c.with_approaches += rs.with_approaches;
    c.single_sens += rs.single_sens;
    c.double_sens += rs.double_sens;
    c.overrides += rs.overrides;
    c.missing_address += rs.missing_address;
    if (rs.radars > 0) c.regions += 1;
    if (rs.last_computed_at) c.last_computed_at = rs.last_computed_at;
    if (rs.status === "ok") c.status = "ok";
    else if (rs.status === "failed" && c.status !== "ok") c.status = "failed";
    else if (rs.status === "stale" && c.status === "pending") c.status = "stale";
  }
  for (const c of Object.values(countries)) {
    c.coverage_pct =
      c.radars === 0
        ? 0
        : Math.round((1000 * c.with_approaches) / c.radars) / 10;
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
      radars: radars.length,
      approaches: approachCount,
      tiles: tileEntries.length,
      by_country: byCountry,
    },
    countries: Object.values(countries).sort((a, b) =>
      a.country.localeCompare(b.country),
    ),
    regions,
    tiles: tileEntries,
    split,
    github_run_url: githubRunUrl,
  };
  writeFileSync(
    join(outDir, "manifest.json"),
    JSON.stringify(manifest, null, 2),
    "utf8",
  );
  return { version, manifest, outDir, tileCount: tileEntries.length };
}

export function readManifest(path) {
  if (!existsSync(path)) return null;
  return JSON.parse(readFileSync(path, "utf8"));
}
