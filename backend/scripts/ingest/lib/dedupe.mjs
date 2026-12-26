/**
 * Idempotent radar + approach matching.
 *
 * Radars: same data.gouv id, or another source within RADAR_MATCH_M
 * (OSM camera vs data.gouv). Prefer the fr_radar_* id.
 *
 * Approaches: same radar and travel direction (bearing within BEARING_MATCH_DEG).
 * OSM and Overture legs of one road collapse to one row; opposite directions stay.
 * Provenance keeps every contributing provider / external id.
 */
import { haversineM, bearingDeltaDeg } from "./geoMath.mjs";

/** Same camera across feeds (PCH ↔ OSM, data.gouv ↔ OSM). */
export const RADAR_MATCH_M = 100;
export const BEARING_MATCH_DEG = 25;

export function mergeProvenance(lists) {
  const byKey = new Map();
  for (const list of lists) {
    for (const entry of list || []) {
      if (!entry || !entry.provider) continue;
      const key = `${entry.provider}|${entry.external_id || ""}`;
      const prev = byKey.get(key);
      if (!prev || String(entry.imported_at || "") >= String(prev.imported_at || "")) {
        byKey.set(key, { ...entry });
      }
    }
  }
  return [...byKey.values()];
}

function provenanceOfApproach(approach) {
  if (Array.isArray(approach.provenance) && approach.provenance.length) {
    return approach.provenance;
  }
  return [
    {
      provider: approach.provider,
      external_id: approach.provider_feature_id,
      dataset_version: approach.dataset_version || null,
      imported_at: approach.updated_at || null,
    },
  ];
}

function bearingsClose(a, b) {
  if (a == null || b == null) return a == null && b == null;
  return bearingDeltaDeg(Number(a), Number(b)) <= BEARING_MATCH_DEG;
}

function canonicalApproachId(approach) {
  const bearing =
    approach.approach_bearing_deg == null
      ? "na"
      : `b${Math.round(Number(approach.approach_bearing_deg))}`;
  return `apr:${approach.radar_id}:${approach.direction || "toward_radar"}:${bearing}`;
}

/**
 * Collapse approaches that describe the same inbound road.
 * Longer geometry wins; provenance is the union. Re-running on the result
 * yields the same ids (idempotent).
 */
export function dedupeApproaches(approaches) {
  const byRadar = new Map();
  for (const approach of approaches || []) {
    const radarId = approach.radar_id;
    if (!byRadar.has(radarId)) byRadar.set(radarId, []);
    byRadar.get(radarId).push(approach);
  }
  const out = [];
  for (const group of byRadar.values()) {
    const kept = [];
    for (const approach of group) {
      const direction = approach.direction || "toward_radar";
      const hit = kept.find(
        (existing) =>
          (existing.direction || "toward_radar") === direction &&
          bearingsClose(existing.approach_bearing_deg, approach.approach_bearing_deg),
      );
      if (!hit) {
        const copy = {
          ...approach,
          direction,
          coordinates: approach.coordinates,
          provenance: mergeProvenance([provenanceOfApproach(approach)]),
        };
        copy.id = canonicalApproachId(copy);
        kept.push(copy);
        continue;
      }
      const incomingLonger = (approach.distance_m || 0) > (hit.distance_m || 0);
      const base = incomingLonger ? { ...approach, direction } : hit;
      const other = incomingLonger ? hit : approach;
      const merged = {
        ...base,
        coordinates: incomingLonger ? approach.coordinates : hit.coordinates,
        provenance: mergeProvenance([
          provenanceOfApproach(hit),
          provenanceOfApproach(approach),
        ]),
        attribution: uniqueJoin(hit.attribution, approach.attribution),
        provider: uniqueJoin(hit.provider, approach.provider, "+"),
        name: base.name || other.name || null,
        ref: base.ref || other.ref || null,
        maxspeed: base.maxspeed ?? other.maxspeed ?? null,
        dataset_version: base.dataset_version || other.dataset_version || null,
        updated_at: later(hit.updated_at, approach.updated_at),
      };
      merged.id = canonicalApproachId(merged);
      const idx = kept.indexOf(hit);
      kept[idx] = merged;
    }
    out.push(...kept);
  }
  return out;
}

function uniqueJoin(a, b, sep = " · ") {
  const parts = [];
  for (const value of String(a || "").split(sep === "+" ? "+" : " · ")) {
    const v = value.trim();
    if (v && !parts.includes(v)) parts.push(v);
  }
  for (const value of String(b || "").split(/[+·]/)) {
    const v = value.trim();
    if (v && !parts.includes(v)) parts.push(v);
  }
  return parts.join(sep);
}

function later(a, b) {
  if (!a) return b || null;
  if (!b) return a;
  return String(a) >= String(b) ? a : b;
}

function provenanceOfRadar(zone) {
  const fromProps = zone.props?.provenance || zone.provenance;
  if (Array.isArray(fromProps) && fromProps.length) return fromProps;
  return [
    {
      provider: zone.source || zone.provider || "unknown",
      external_id: zone.id,
      dataset_version: zone.props?.dataset_version || null,
      imported_at: zone.updated_at || null,
    },
  ];
}

function preferRadarId(a, b) {
  // Official national feeds beat OSM node ids; FR and LU keep their own prefix.
  const score = (id) => {
    const s = String(id);
    if (s.startsWith("fr_radar_") || s.startsWith("lu_radar_")) return 2;
    return 1;
  };
  return score(a) >= score(b) ? a : b;
}

/**
 * Same-camera check: distance within RADAR_MATCH_M.
 * Optional type hint (FIXE/ETT/…) — different types still merge when ≤40 m
 * (typical PCH↔OSM offset); beyond that require matching/empty types.
 */
export function radarsMatch(a, b, { matchM = RADAR_MATCH_M } = {}) {
  if (!a || !b) return false;
  if (a.id && b.id && a.id === b.id) return true;
  const dist = haversineM(a.lat, a.lon, b.lat, b.lon);
  if (dist > matchM) return false;
  if (dist <= 40) return true;
  const typeOf = (z) =>
    String(z.props?.type || z.type || "")
      .trim()
      .toUpperCase();
  const ta = typeOf(a);
  const tb = typeOf(b);
  if (!ta || !tb) return true;
  return ta === tb;
}

/**
 * Ids present in `before` but not in `after` (dropped by merge).
 * Used to DELETE stale osm_node_* rows after a Luxembourg/France seed.
 */
export function orphanRadarIds(before, after) {
  const kept = new Set((after || []).map((z) => z.id));
  const out = [];
  for (const z of before || []) {
    if (z?.id && !kept.has(z.id)) out.push(z.id);
  }
  return [...new Set(out)];
}

/**
 * OSM-only fallback (PCH unreachable) must not insert osm_node_* beside
 * lu_radar_* already in D1 from the last successful PCH seed.
 */
export function mergeOsmFallbackWithExistingLu(incoming, existingLu) {
  const lu = (existingLu || []).filter((z) =>
    String(z?.id || "").startsWith("lu_radar_"),
  );
  if (!lu.length) {
    return { rows: incoming || [], dropIds: [] };
  }
  const before = [...lu, ...(incoming || [])];
  const rows = dedupeRadars(before).map((z) => ({
    ...z,
    source: "luxembourg-radars",
  }));
  return { rows, dropIds: orphanRadarIds(before, rows) };
}

/** osm_node_* that sit on a canonical lu_radar_* (same camera). */
export function osmIdsMatchingLuRadars(osmRows, luRows) {
  // Only compare against official LU ids. Passing kept osm_node_* rows would
  // match a camera to itself and delete unmatched OSM complement radars.
  const lu = (luRows || []).filter((z) =>
    String(z?.id || "").startsWith("lu_radar_"),
  );
  const stale = [];
  for (const osm of osmRows || []) {
    if (!osm?.id) continue;
    if (lu.some((row) => radarsMatch(row, osm))) stale.push(osm.id);
  }
  return [...new Set(stale)];
}

/** One zone per data.gouv id or per location within RADAR_MATCH_M. */
export function dedupeRadars(zones) {
  const kept = [];
  for (const zone of zones || []) {
    const hit = kept.find((existing) => radarsMatch(existing, zone));
    if (!hit) {
      const copy = {
        ...zone,
        props: {
          ...(zone.props || {}),
          provenance: mergeProvenance([provenanceOfRadar(zone)]),
        },
      };
      kept.push(copy);
      continue;
    }
    const keepId = preferRadarId(hit.id, zone.id);
    const primary = keepId === hit.id ? hit : zone;
    const secondary = primary === hit ? zone : hit;
    const merged = {
      ...primary,
      id: keepId,
      lat: primary.lat,
      lon: primary.lon,
      vma: primary.vma ?? secondary.vma ?? null,
      kind: primary.kind || secondary.kind,
      source: canonicalRadarSource(keepId, hit.source, zone.source),
      updated_at: later(hit.updated_at, zone.updated_at),
      props: {
        ...(secondary.props || {}),
        ...(primary.props || {}),
        provenance: mergeProvenance([
          provenanceOfRadar(hit),
          provenanceOfRadar(zone),
        ]),
      },
    };
    const idx = kept.indexOf(hit);
    kept[idx] = merged;
  }
  return kept;
}

function canonicalRadarSource(keepId, ...sources) {
  const id = String(keepId || "");
  if (id.startsWith("fr_radar_") || sources.includes("france-radars")) {
    return "france-radars";
  }
  if (
    id.startsWith("lu_radar_") ||
    id.startsWith("osm_node_") ||
    sources.includes("luxembourg-radars")
  ) {
    return "luxembourg-radars";
  }
  for (const s of sources) {
    if (s && s !== "osm") return s;
  }
  return sources.find(Boolean) || "osm";
}
