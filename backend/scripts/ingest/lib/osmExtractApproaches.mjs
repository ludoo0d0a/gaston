/**
 * Extract upstream road approaches from an OSM PBF/XML near radars.
 *
 * Prefers a regional Geofabrik extract (GHA-friendly). Uses osmium tags-filter
 * when available, else a lightweight XML/JSON path for fixtures.
 *
 * Ways that share nodes are chained so mid-road radars get curved approaches
 * instead of a 2-node stub. Bidirectional radars emit two opposite inbound legs.
 */
import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import {
  ATTRIBUTION,
  PROVIDERS,
  buildApproach,
  defaultUpstreamMeters,
} from "./radarApproachSchema.mjs";
import {
  minDistToPolylineM,
  splitApproachesAtRadar,
  bearingDeltaDeg,
  bearingDeg,
  polylineLengthM,
  haversineM,
} from "./geoMath.mjs";

const GEOFABRIK_BASE = "https://download.geofabrik.de";
/** Carriageways only — never footway/cycleway/path (those caused LU block loops). */
export const DRIVABLE = new Set([
  "motorway",
  "motorway_link",
  "trunk",
  "trunk_link",
  "primary",
  "primary_link",
  "secondary",
  "secondary_link",
  "tertiary",
  "tertiary_link",
  "unclassified",
  "residential",
  "living_street",
  "service",
]);

/** osmium tags-filter expression: only drivable highway values. */
export const OSMIUM_DRIVABLE_FILTER = `w/highway=${[...DRIVABLE].join(",")}`;

const CLASS_RANK = {
  motorway: 0,
  motorway_link: 1,
  trunk: 2,
  trunk_link: 3,
  primary: 4,
  primary_link: 5,
  secondary: 6,
  secondary_link: 7,
  tertiary: 8,
  tertiary_link: 9,
  unclassified: 10,
  residential: 11,
  living_street: 12,
  service: 13,
};

/** C1: if ≥2 candidates score within this gap, stop (ambiguous fork). */
export const EQUAL_SCORE_EPS = 8;
/** Max turn (degrees) to accept a continuation. */
export const MAX_TURN_DEG = 60;
/** C3: prefer non-*_link / non-service. */
export const LINK_SCORE_PENALTY = 25;
export const SERVICE_SCORE_PENALTY = 40;

export function geofabrikUrl(relativePath) {
  return `${GEOFABRIK_BASE}/${relativePath}`;
}

/** DOM extracts live outside europe/france on the openstreetmap.fr mirror. */
const OSM_FR_DOM_EXTRACT = {
  guadeloupe: "central-america/guadeloupe-latest.osm.pbf",
  martinique: "central-america/martinique-latest.osm.pbf",
  guyane: "south-america/guyane-latest.osm.pbf",
  reunion: "africa/reunion-latest.osm.pbf",
};

/**
 * openstreetmap.fr extract mirror. Hyphenated Geofabrik région folders become
 * underscores, and the nested région directory is flattened.
 */
export function osmFrExtractUrl(relativePath) {
  const p = String(relativePath);
  if (p.startsWith("europe/luxembourg/")) {
    return "https://download.openstreetmap.fr/extracts/europe/luxembourg-latest.osm.pbf";
  }
  const m = /^europe\/france\/[^/]+\/(.+)-latest\.osm\.pbf$/.exec(p);
  if (!m) return `https://download.openstreetmap.fr/extracts/${p}`;
  const slug = m[1].replaceAll("-", "_");
  const hyphen = m[1];
  if (OSM_FR_DOM_EXTRACT[hyphen]) {
    return `https://download.openstreetmap.fr/extracts/${OSM_FR_DOM_EXTRACT[hyphen]}`;
  }
  return `https://download.openstreetmap.fr/extracts/europe/france/${slug}-latest.osm.pbf`;
}

export function normalizeRoadName(name) {
  if (!name) return null;
  return String(name)
    .normalize("NFD")
    .replace(/\p{M}/gu, "")
    .replace(/\s+/g, " ")
    .trim()
    .toLowerCase();
}

/** Snap score: prefer closer, then higher road class (lower rank). */
export function snapScore(distM, highway) {
  const rank = CLASS_RANK[highway] ?? 20;
  return distM + rank * 2.5;
}

export function parseOsmWays(xmlText) {
  const nodes = new Map();
  const nodeRe = /<node\s+id="(\d+)"[^>]*lat="([^"]+)"[^>]*lon="([^"]+)"/g;
  let m;
  while ((m = nodeRe.exec(xmlText))) {
    nodes.set(m[1], [Number(m[3]), Number(m[2])]); // lon, lat
  }

  const ways = [];
  const wayBlocks = xmlText.split(/<way\s+/).slice(1);
  for (const block of wayBlocks) {
    const idMatch = /^id="(\d+)"/.exec(block);
    if (!idMatch) continue;
    const wayId = idMatch[1];
    const nds = [...block.matchAll(/<nd\s+ref="(\d+)"/g)].map((x) => x[1]);
    const tags = {};
    for (const tm of block.matchAll(/<tag\s+k="([^"]+)"\s+v="([^"]+)"/g)) {
      tags[tm[1]] = tm[2];
    }
    if (!tags.highway || !DRIVABLE.has(tags.highway)) continue;
    const coords = nds.map((id) => nodes.get(id)).filter(Boolean);
    if (coords.length < 2) continue;
    ways.push({ id: wayId, tags, coords, nds });
  }
  return ways;
}

/** G2: parse type=enforcement relations (device / from / to). */
export function parseOsmEnforcementRelations(xmlText) {
  const out = [];
  const blocks = xmlText.split(/<relation\s+/).slice(1);
  for (const block of blocks) {
    const idMatch = /^id="(\d+)"/.exec(block);
    if (!idMatch) continue;
    const tags = {};
    for (const tm of block.matchAll(/<tag\s+k="([^"]+)"\s+v="([^"]+)"/g)) {
      tags[tm[1]] = tm[2];
    }
    if (tags.type !== "enforcement") continue;
    const members = [];
    for (const mm of block.matchAll(
      /<member\s+type="([^"]+)"\s+ref="(\d+)"\s+role="([^"]+)"/g,
    )) {
      members.push({ type: mm[1], ref: mm[2], role: mm[3] });
    }
    const device = members.find((m) => m.role === "device");
    const from = members.filter((m) => m.role === "from").map((m) => m.ref);
    const to = members.filter((m) => m.role === "to").map((m) => m.ref);
    out.push({
      id: idMatch[1],
      tags,
      device,
      fromWayIds: from,
      toWayIds: to,
    });
  }
  return out;
}

export function isRoundabout(tags) {
  return String(tags?.junction || "").toLowerCase() === "roundabout";
}

export function isLinkHighway(highway) {
  return String(highway || "").endsWith("_link");
}

export function isServiceHighway(highway) {
  return String(highway || "") === "service";
}

function normalizeRef(ref) {
  if (!ref) return null;
  return String(ref).replace(/\s+/g, "").toUpperCase();
}

function wayName(tags) {
  return normalizeRoadName(tags?.name || tags?.["name:fr"]);
}

/**
 * Continuity score extras (C3): prefer non-link / non-service.
 */
export function continuationScoreExtras(highway) {
  let p = 0;
  if (isLinkHighway(highway)) p += LINK_SCORE_PENALTY;
  if (isServiceHighway(highway)) p += SERVICE_SCORE_PENALTY;
  return p;
}

/**
 * Chain ways that share endpoint nodes, starting from the seed under the radar.
 *
 * Owner policy:
 * - A2: no name/ref → same highway class + smallest turn (+ C1 + safeguards)
 * - B1: always stop at a name change
 * - C1+C3: stop on ambiguous equal-score forks; prefer non-link / non-service
 * - D1: never enter junction=roundabout
 * - E1: stay on snapped carriageway (no class change, no revisit, turn limit)
 * Safeguards: never revisit way/node; max corridor length by road class; stop at class change.
 */
export function chainWaysFromSeed(ways, seed, {
  maxWays = 40,
  maxLengthM = null,
} = {}) {
  const byEnd = new Map();
  for (const w of ways) {
    if (!DRIVABLE.has(w.tags?.highway)) continue;
    if (isRoundabout(w.tags)) continue;
    const a = w.nds[0];
    const b = w.nds[w.nds.length - 1];
    if (!byEnd.has(a)) byEnd.set(a, []);
    if (!byEnd.has(b)) byEnd.set(b, []);
    byEnd.get(a).push({ w, at: "start" });
    byEnd.get(b).push({ w, at: "end" });
  }

  const seedRef = normalizeRef(seed.tags.ref);
  const seedName = wayName(seed.tags);
  const seedClass = seed.tags.highway;
  const lengthCap =
    maxLengthM != null && Number.isFinite(maxLengthM)
      ? maxLengthM
      : defaultUpstreamMeters(seedClass) * 2;

  const usedWays = new Set([seed.id]);
  const usedNodes = new Set(seed.nds);
  let nds = [...seed.nds];
  let coords = seed.coords.map((c) => [...c]);
  const wayIds = [seed.id];
  let forwardTipName = seedName;
  let backwardTipName = seedName;

  /** Continuity gate for a candidate way given the tip way's identity. */
  const canUse = (w, tipName) => {
    if (usedWays.has(w.id)) return false;
    if (!DRIVABLE.has(w.tags?.highway)) return false;
    if (isRoundabout(w.tags)) return false; // D1
    // Never revisit an interior node already on the corridor.
    for (let i = 1; i < w.nds.length - 1; i++) {
      if (usedNodes.has(w.nds[i])) return false;
    }
    // E1 / A2: stop at class change.
    if (w.tags.highway !== seedClass) return false;
    // Ref continuity when seed has a ref.
    if (seedRef) {
      const wr = normalizeRef(w.tags.ref);
      if (wr && wr !== seedRef) return false;
    }
    // B1: always stop at a name change.
    const wn = wayName(w.tags);
    if (tipName && wn && tipName !== wn) return false;
    if (seedName && wn && seedName !== wn) return false;
    if (seedName && !wn) return false; // left the named road
    if (seedName && wn !== seedName) return false;
    return true;
  };

  const tipBearing = (forward) => {
    if (coords.length < 2) return null;
    if (forward) {
      const a = coords[coords.length - 2];
      const b = coords[coords.length - 1];
      return bearingDeg(a[0], a[1], b[0], b[1]);
    }
    const a = coords[1];
    const b = coords[0];
    return bearingDeg(a[0], a[1], b[0], b[1]);
  };

  const appendOrientation = (w, at, forward) => {
    let addCoords;
    if (forward) {
      addCoords =
        at === "start"
          ? w.coords.slice(1)
          : [...w.coords].reverse().slice(1);
    } else {
      addCoords =
        at === "end"
          ? w.coords.slice(0, -1)
          : [...w.coords].reverse().slice(0, -1);
    }
    if (addCoords.length === 0) return null;
    return addCoords;
  };

  const grow = (forward) => {
    let changed = true;
    let addedWays = 0;
    const startLen = polylineLengthM(coords);
    // Cap each direction from the seed. A shared cap lets the downstream
    // walk exhaust the budget so the inbound (upstream) side never grows
    // (A31 fr_radar_113 stayed a 223 m stub).
    while (changed && addedWays < maxWays) {
      changed = false;
      if (polylineLengthM(coords) - startLen >= lengthCap) return;
      const tip = forward ? nds[nds.length - 1] : nds[0];
      const incoming = tipBearing(forward);
      const tipName = forward ? forwardTipName : backwardTipName;
      const candidates = (byEnd.get(tip) || []).filter((c) => {
        if (!canUse(c.w, tipName)) return false;
        // Other endpoint of candidate must not already be visited (loop guard).
        const other =
          c.at === "start" ? c.w.nds[c.w.nds.length - 1] : c.w.nds[0];
        if (usedNodes.has(other)) return false;
        return true;
      });
      if (candidates.length === 0) return;

      const scored = [];
      for (const c of candidates) {
        const add = appendOrientation(c.w, c.at, forward);
        if (!add || add.length === 0) continue;
        const tipCoord = forward ? coords[coords.length - 1] : coords[0];
        const nextCoord = forward ? add[0] : add[add.length - 1];
        const outB = bearingDeg(
          tipCoord[0],
          tipCoord[1],
          nextCoord[0],
          nextCoord[1],
        );
        const turn = incoming == null ? 0 : bearingDeltaDeg(incoming, outB);
        if (turn > MAX_TURN_DEG) continue; // E1 dual-carriageway / U-turn
        const score = turn + continuationScoreExtras(c.w.tags.highway);
        scored.push({ c, turn, score, add });
      }
      if (scored.length === 0) return;
      scored.sort((a, b) => a.score - b.score || a.turn - b.turn);
      // C1: ambiguous fork → stop.
      if (
        scored.length >= 2 &&
        Math.abs(scored[1].score - scored[0].score) <= EQUAL_SCORE_EPS
      ) {
        return;
      }
      const best = scored[0];
      const { w, at } = best.c;
      usedWays.add(w.id);
      for (const n of w.nds) usedNodes.add(n);
      wayIds.push(w.id);
      addedWays += 1;
      const wn = wayName(w.tags);
      if (forward) {
        forwardTipName = wn || tipName;
        if (at === "start") {
          nds = nds.concat(w.nds.slice(1));
          coords = coords.concat(w.coords.slice(1).map((c) => [...c]));
        } else {
          nds = nds.concat([...w.nds].reverse().slice(1));
          coords = coords.concat(
            [...w.coords].reverse().slice(1).map((c) => [...c]),
          );
        }
      } else {
        backwardTipName = wn || tipName;
        if (at === "end") {
          nds = w.nds.slice(0, -1).concat(nds);
          coords = w.coords.slice(0, -1).map((c) => [...c]).concat(coords);
        } else {
          nds = [...w.nds].reverse().slice(0, -1).concat(nds);
          coords = [...w.coords]
            .reverse()
            .slice(0, -1)
            .map((c) => [...c])
            .concat(coords);
        }
      }
      if (polylineLengthM(coords) - startLen > lengthCap) return;
      changed = true;
    }
  };

  grow(true);
  grow(false);
  return { coords, wayIds, tags: seed.tags };
}

/**
 * Parse OSM XML and extract approaches for radars.
 * @param {Array<{id,lat,lon,bidirectional?:boolean,direction?:string|null}>} radars
 */
export function extractApproachesFromOsmXml(xmlText, radars, { datasetVersion = null } = {}) {
  const ways = parseOsmWays(xmlText);
  const enforcements = parseOsmEnforcementRelations(xmlText);
  const nodes = parseOsmNodes(xmlText);
  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion,
    featureIdOf: (chain) => `way/${chain.wayIds[0]}+${chain.wayIds.length}`,
    enforcements,
    nodes,
  });
}

/** Node id → [lon, lat] for enforcement device matching. */
export function parseOsmNodes(xmlText) {
  const nodes = new Map();
  const nodeRe = /<node\s+id="(\d+)"[^>]*lat="([^"]+)"[^>]*lon="([^"]+)"/g;
  let m;
  while ((m = nodeRe.exec(xmlText))) {
    nodes.set(m[1], [Number(m[3]), Number(m[2])]);
  }
  return nodes;
}

/**
 * G2: find enforcement relation whose device is near the radar (or on snap way).
 */
export function findEnforcementForRadar(radar, enforcements, nodes, wayById, snapM = 40) {
  if (!enforcements?.length) return null;
  let best = null;
  let bestDist = Infinity;
  for (const rel of enforcements) {
    let dist = Infinity;
    if (rel.device?.type === "node" && nodes?.has(rel.device.ref)) {
      const [lon, lat] = nodes.get(rel.device.ref);
      dist = haversineM(lat, lon, radar.lat, radar.lon);
    } else if (rel.device?.type === "way" && wayById?.has(rel.device.ref)) {
      dist = minDistToPolylineM(
        wayById.get(rel.device.ref).coords,
        radar.lat,
        radar.lon,
      );
    }
    if (dist <= snapM && dist < bestDist) {
      bestDist = dist;
      best = rel;
    }
  }
  return best;
}

/**
 * Travel bearing of the polyline segment nearest the radar.
 * `reverse` is for oneway=-1 (traffic opposite to node order).
 */
export function polylineTravelBearingAt(coords, lat, lon, reverse = false) {
  if (!coords || coords.length < 2) return null;
  let best = Infinity;
  let brg = null;
  for (let i = 1; i < coords.length; i++) {
    const a = coords[i - 1];
    const b = coords[i];
    const midLat = (a[1] + b[1]) / 2;
    const midLon = (a[0] + b[0]) / 2;
    const dist = Math.min(
      haversineM(lat, lon, a[1], a[0]),
      haversineM(lat, lon, b[1], b[0]),
      haversineM(lat, lon, midLat, midLon),
    );
    if (dist < best) {
      best = dist;
      brg = reverse
        ? bearingDeg(b[0], b[1], a[0], a[1])
        : bearingDeg(a[0], a[1], b[0], b[1]);
    }
  }
  return brg;
}

/**
 * F3: parse OSM direction tag (degrees or cardinal) into a preferred inbound bearing.
 * @returns {number|null}
 */
export function parseOsmDirectionBearing(raw) {
  if (raw == null || raw === "") return null;
  const s = String(raw).trim().toLowerCase();
  const asNum = Number.parseFloat(s);
  if (Number.isFinite(asNum)) return ((asNum % 360) + 360) % 360;
  const card = {
    n: 0,
    north: 0,
    ne: 45,
    e: 90,
    east: 90,
    se: 135,
    s: 180,
    south: 180,
    sw: 225,
    w: 270,
    west: 270,
    nw: 315,
  };
  if (s in card) return card[s];
  return null;
}

/**
 * F3+F1 / G2: decide which inbound legs to keep.
 * - Enforcement from/to → dual legs when both sides known, else the known side
 * - Explicit radar.bidirectional / OSM direction → dual or single matching bearing
 * - Else → single best leg (longest) — no false double-sens
 */
export function selectApproachLegs(legs, {
  bidirectional = false,
  directionBearing = null,
  enforcement = null,
  radar = null,
  oneway = null,
} = {}) {
  if (!legs?.length) return [];
  // E1 + F3: a one-way carriageway has a single legal inbound direction.
  if (oneway === 1 || oneway === -1) {
    if (directionBearing != null && Number.isFinite(directionBearing) && legs.length >= 2) {
      const ranked = [...legs].sort(
        (a, b) =>
          bearingDeltaDeg(a.bearing_deg, directionBearing) -
          bearingDeltaDeg(b.bearing_deg, directionBearing),
      );
      return [ranked[0]];
    }
    return [pickPrimaryLeg(legs, radar)];
  }
  if (enforcement && (enforcement.fromWayIds?.length || enforcement.toWayIds?.length)) {
    // G2: both from and to ⇒ two legs; one side ⇒ single (still use geometry split).
    if (enforcement.fromWayIds?.length && enforcement.toWayIds?.length && legs.length >= 2) {
      return legs;
    }
  }
  if (bidirectional === true && legs.length >= 2) return legs;
  if (directionBearing != null && Number.isFinite(directionBearing) && legs.length >= 2) {
    // Prefer the leg whose travel bearing is closest to the enforced direction.
    const ranked = [...legs].sort(
      (a, b) =>
        bearingDeltaDeg(a.bearing_deg, directionBearing) -
        bearingDeltaDeg(b.bearing_deg, directionBearing),
    );
    return [ranked[0]];
  }
  // F1: single leg — best snap, then radar on the right (FR/LU), then longest.
  return [pickPrimaryLeg(legs, radar)];
}

export function matchWaysToRadars(
  ways,
  radars,
  { provider, datasetVersion, featureIdOf, enforcements = [], nodes = null } = {},
) {
  const now = new Date().toISOString();
  const out = [];
  /** Carriageway centerlines can sit >80 m from gantries / median radars.
   *  tunnel=yes ways (e.g. Tunnel du Mont-Blanc) are valid snaps — they are
   *  drivable trunks, not pedestrian shortcuts. */
  const SNAP_M = 120;
  const drivables = ways.filter(
    (w) => DRIVABLE.has(w.tags?.highway) && !isRoundabout(w.tags),
  );
  const wayById = new Map(drivables.map((w) => [w.id, w]));
  const skipReasons = {
    no_drivable_snap: 0,
    empty_legs: 0,
    disabled_override: 0,
  };

  for (const radar of radars) {
    if (radar?.override?.disabled || radar?.disabled) {
      skipReasons.disabled_override += 1;
      continue;
    }
    const enforcement = findEnforcementForRadar(
      radar,
      enforcements,
      nodes,
      wayById,
    );

    const candidates = [];
    for (const way of drivables) {
      const dist = minDistToPolylineM(way.coords, radar.lat, radar.lon);
      if (dist > SNAP_M) continue;
      let score = snapScore(dist, way.tags.highway);
      // G2: prefer enforcement from/to/device ways as seed.
      if (enforcement) {
        const ids = new Set([
          ...(enforcement.fromWayIds || []),
          ...(enforcement.toWayIds || []),
          enforcement.device?.type === "way" ? enforcement.device.ref : null,
        ]);
        if (ids.has(way.id)) score -= 50;
      }
      candidates.push({ way, dist, score });
    }
    candidates.sort((a, b) => a.score - b.score || a.dist - b.dist);
    if (candidates.length === 0) {
      skipReasons.no_drivable_snap += 1;
      continue;
    }

    const seed = candidates[0].way;
    const chain = chainWaysFromSeed(drivables, seed);
    const roadClass = chain.tags.highway || chain.tags.class || null;
    const maxM = defaultUpstreamMeters(roadClass);
    const legs = splitApproachesAtRadar(chain.coords, radar.lat, radar.lon, maxM);
    if (legs.length === 0) {
      skipReasons.empty_legs += 1;
      continue;
    }

    const onewayTag = chain.tags.oneway;
    let oneway = null;
    if (onewayTag === "yes" || onewayTag === "1" || onewayTag === "true") oneway = 1;
    else if (onewayTag === "-1") oneway = -1;
    else if (onewayTag === "no" || onewayTag === "0") oneway = 0;

    const directionBearing =
      parseOsmDirectionBearing(radar.direction) ??
      parseOsmDirectionBearing(chain.tags.direction) ??
      parseOsmDirectionBearing(enforcement?.tags?.direction) ??
      (oneway === 1 || oneway === -1
        ? polylineTravelBearingAt(
            chain.coords,
            radar.lat,
            radar.lon,
            oneway === -1,
          )
        : null);

    const selected = selectApproachLegs(legs, {
      bidirectional: radar.bidirectional === true,
      directionBearing,
      enforcement,
      radar,
      oneway,
    });

    const maxspeed = parseMaxspeed(chain.tags.maxspeed);
    const featureId = featureIdOf(chain);

    for (const leg of selected) {
      if (!leg || leg.coordinates.length < 2) continue;
      try {
        out.push(
          buildApproach({
            provider,
            radar_id: radar.id,
            provider_feature_id: featureId,
            road_class: roadClass,
            name: chain.tags.name || chain.tags["name:fr"] || null,
            ref: chain.tags.ref || null,
            maxspeed,
            oneway,
            direction: "toward_radar",
            approach_bearing_deg: leg.bearing_deg,
            distance_m: leg.distance_m,
            coordinates: leg.coordinates,
            radar_lat: radar.lat,
            radar_lon: radar.lon,
            dataset_version: datasetVersion,
            attribution: ATTRIBUTION[provider] || ATTRIBUTION.osm,
            updated_at: now,
          }),
        );
      } catch {
        /* skip invalid */
      }
    }
  }
  out.skipReasons = skipReasons;
  out.snapM = SNAP_M;
  return out;
}

/** Point ~`meters` before the tip, so heading uses the local tangent. */
function pointBeforeTip(coords, meters = 30) {
  const tip = coords[coords.length - 1];
  let remaining = meters;
  for (let i = coords.length - 1; i > 0; i--) {
    const a = coords[i];
    const b = coords[i - 1];
    const d = haversineM(a[1], a[0], b[1], b[0]);
    if (d >= remaining && d > 0) {
      const t = remaining / d;
      return [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
    }
    remaining -= d;
  }
  return coords[0];
}

/** Cross product: negative ⇒ radar is on the right of travel toward the tip. */
export function radarRightScore(leg, radar) {
  const c = leg?.coordinates;
  if (!radar || !c || c.length < 2) return 0;
  const a = pointBeforeTip(c, 30);
  const b = c[c.length - 1];
  const mx = 111320 * Math.cos((radar.lat * Math.PI) / 180);
  const my = 111320;
  const vx = (b[0] - a[0]) * mx;
  const vy = (b[1] - a[1]) * my;
  const wx = (radar.lon - b[0]) * mx;
  const wy = (radar.lat - b[1]) * my;
  return vx * wy - vy * wx;
}

function pickPrimaryLeg(legs, radar = null) {
  if (legs.length === 1) return legs[0];
  const tipDist = (leg) => {
    if (!radar || !leg?.coordinates?.length) return 0;
    const tip = leg.coordinates[leg.coordinates.length - 1];
    return haversineM(tip[1], tip[0], radar.lat, radar.lon);
  };
  // Best snap, then radar on the right-hand side (FR/LU), then longer corridor.
  return [...legs].sort((a, b) => {
    const snap = tipDist(a) - tipDist(b);
    if (Math.abs(snap) > 5) return snap;
    const right = radarRightScore(a, radar) - radarRightScore(b, radar);
    if (Math.abs(right) > 20) return right;
    return b.distance_m - a.distance_m;
  })[0];
}

function parseMaxspeed(raw) {
  if (raw == null || raw === "") return null;
  const s = String(raw).toLowerCase().replace("km/h", "").replace("kmh", "").trim();
  const n = Number.parseInt(s, 10);
  return Number.isFinite(n) ? n : null;
}

function runOsmium(args) {
  return spawnSync("osmium", args, {
    encoding: "utf8",
    maxBuffer: 50 * 1024 * 1024,
  });
}

/**
 * tags-filter highways → optional bbox extract around radars → GeoJSON.
 * Bbox trim keeps large régions (Rhône-Alpes, PACA…) within GHA disk/RAM.
 */
export function pbfToHighwayGeoJson(pbfPath, outPath, { bbox = null } = {}) {
  const highwaysPbf = outPath + ".highways.pbf";
  const filter = runOsmium([
    "tags-filter",
    pbfPath,
    OSMIUM_DRIVABLE_FILTER,
    "-o",
    highwaysPbf,
    "--overwrite",
  ]);
  if (filter.status !== 0) {
    return { ok: false, error: filter.stderr || filter.stdout || "osmium tags-filter failed" };
  }

  let exportInput = highwaysPbf;
  if (
    bbox &&
    Number.isFinite(bbox.minLon) &&
    Number.isFinite(bbox.minLat) &&
    Number.isFinite(bbox.maxLon) &&
    Number.isFinite(bbox.maxLat)
  ) {
    const clipped = outPath + ".bbox.pbf";
    const extract = runOsmium([
      "extract",
      "-b",
      `${bbox.minLon},${bbox.minLat},${bbox.maxLon},${bbox.maxLat}`,
      highwaysPbf,
      "-o",
      clipped,
      "--overwrite",
      "--strategy",
      "complete_ways",
    ]);
    if (extract.status === 0) {
      exportInput = clipped;
    } else {
      console.warn(
        JSON.stringify({
          event: "osmium_extract_skip",
          error: extract.stderr || extract.stdout || "extract failed",
        }),
      );
    }
  }

  const exportRes = runOsmium([
    "export",
    exportInput,
    "-o",
    outPath,
    "--overwrite",
    "-f",
    "geojson",
  ]);
  if (exportRes.status !== 0) {
    return { ok: false, error: exportRes.stderr || exportRes.stdout || "osmium export failed" };
  }
  return { ok: true };
}

/**
 * GeoJSON from osmium has no shared node ids. Endpoints that land on the same
 * coordinate must share an id, otherwise chaining stops at the first way and a
 * unidirectional radar keeps only the short downstream stub (opposite the
 * real approach — Audun 51515 was bearing ~233° instead of ~27°).
 */
function endpointNodeId(endpointIds, coord) {
  const key = `${Number(coord[0]).toFixed(5)},${Number(coord[1]).toFixed(5)}`;
  let id = endpointIds.get(key);
  if (!id) {
    id = `e${endpointIds.size + 1}`;
    endpointIds.set(key, id);
  }
  return id;
}

export function waysFromHighwayGeoJson(geojsonText) {
  const fc = JSON.parse(geojsonText);
  const ways = [];
  const endpointIds = new Map();
  let interior = 0;
  for (const f of fc.features || []) {
    if (!f.geometry || f.geometry.type !== "LineString") continue;
    const props = f.properties || {};
    const highway = props.highway;
    if (!DRIVABLE.has(highway)) continue;
    const id = String(props.id || props["@id"] || props.osm_id || ways.length);
    const coords = f.geometry.coordinates;
    if (!Array.isArray(coords) || coords.length < 2) continue;
    const nds = coords.map((c, i) => {
      if (i === 0 || i === coords.length - 1) return endpointNodeId(endpointIds, c);
      interior += 1;
      return `i${interior}`;
    });
    ways.push({
      id: id.replace(/^way\//, ""),
      tags: {
        highway,
        name: props.name,
        ref: props.ref,
        maxspeed: props.maxspeed,
        oneway: props.oneway,
        junction: props.junction,
        direction: props.direction,
        tunnel: props.tunnel,
      },
      coords,
      nds,
    });
  }
  return ways;
}

export function extractApproachesFromHighwayGeoJson(
  geojsonText,
  radars,
  { datasetVersion = null } = {},
) {
  const ways = waysFromHighwayGeoJson(geojsonText);
  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion: datasetVersion || "geojson",
    featureIdOf: (chain) => `way/${chain.wayIds[0]}+${chain.wayIds.length}`,
  });
}

/** Export type=enforcement relations (+ referenced nodes/ways) as OSM XML for G2. */
export function pbfToEnforcementXml(pbfPath, outPath, { bbox = null } = {}) {
  const filtered = outPath + ".pbf";
  const filter = runOsmium([
    "tags-filter",
    pbfPath,
    "r/type=enforcement",
    "-o",
    filtered,
    "--overwrite",
  ]);
  if (filter.status !== 0) {
    return { ok: false, error: filter.stderr || filter.stdout || "enforcement tags-filter failed" };
  }
  let exportInput = filtered;
  if (
    bbox &&
    Number.isFinite(bbox.minLon) &&
    Number.isFinite(bbox.minLat) &&
    Number.isFinite(bbox.maxLon) &&
    Number.isFinite(bbox.maxLat)
  ) {
    const clipped = outPath + ".bbox.pbf";
    const extract = runOsmium([
      "extract",
      "-b",
      `${bbox.minLon},${bbox.minLat},${bbox.maxLon},${bbox.maxLat}`,
      filtered,
      "-o",
      clipped,
      "--overwrite",
      "--strategy",
      "complete_ways",
    ]);
    if (extract.status === 0) exportInput = clipped;
  }
  const exportRes = runOsmium([
    "cat",
    exportInput,
    "-o",
    outPath,
    "--overwrite",
    "-f",
    "osm",
  ]);
  if (exportRes.status !== 0) {
    return { ok: false, error: exportRes.stderr || exportRes.stdout || "enforcement cat failed" };
  }
  return { ok: true };
}

const OVERPASS_ENDPOINTS = [
  "https://overpass.openstreetmap.fr/api/interpreter",
  "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
  "https://overpass.private.coffee/api/interpreter",
];

/**
 * Fetch drivable highway LineStrings for a bbox via Overpass (GeoJSON FeatureCollection text).
 * Used to supplement Geofabrik extracts that clip at national borders (LU↔BE/DE).
 */
export async function fetchOverpassDrivableGeoJson(bbox, { timeoutSec = 180 } = {}) {
  const { minLat, minLon, maxLat, maxLon } = bbox;
  const hw = [...DRIVABLE].join("|");
  const query = `
[out:json][timeout:${timeoutSec}];
way["highway"~"^(${hw})$"](${minLat},${minLon},${maxLat},${maxLon});
out geom;
`.trim();
  let lastErr = null;
  for (const endpoint of OVERPASS_ENDPOINTS) {
    const ctrl = new AbortController();
    const t = setTimeout(() => ctrl.abort(), (timeoutSec + 30) * 1000);
    try {
      const res = await fetch(endpoint, {
        method: "POST",
        signal: ctrl.signal,
        headers: {
          "user-agent":
            "Mozilla/5.0 (compatible; gaston-backend-ingest/0.1; +https://github.com/geoking)",
          "content-type": "application/x-www-form-urlencoded",
        },
        body: `data=${encodeURIComponent(query)}`,
      });
      const body = await res.text();
      if (!res.ok) throw new Error(`Overpass HTTP ${res.status}`);
      const data = JSON.parse(body);
      const features = [];
      for (const el of data.elements || []) {
        if (el.type !== "way" || !Array.isArray(el.geometry) || el.geometry.length < 2) continue;
        const highway = el.tags?.highway;
        if (!DRIVABLE.has(highway)) continue;
        features.push({
          type: "Feature",
          properties: {
            id: `way/${el.id}`,
            highway,
            name: el.tags?.name,
            ref: el.tags?.ref,
            maxspeed: el.tags?.maxspeed,
            oneway: el.tags?.oneway,
            junction: el.tags?.junction,
            direction: el.tags?.direction,
            tunnel: el.tags?.tunnel,
          },
          geometry: {
            type: "LineString",
            coordinates: el.geometry.map((g) => [g.lon, g.lat]),
          },
        });
      }
      return JSON.stringify({ type: "FeatureCollection", features });
    } catch (err) {
      lastErr = err;
      console.warn(
        JSON.stringify({
          event: "overpass_drivable_retry",
          endpoint,
          error: String(err?.message || err),
        }),
      );
    } finally {
      clearTimeout(t);
    }
  }
  throw lastErr || new Error("Overpass drivable fetch failed");
}

/** Merge way lists by id; keep the longer geometry when both exist. */
export function mergeWaysById(primary, extra) {
  const byId = new Map();
  for (const w of primary || []) byId.set(String(w.id), w);
  for (const w of extra || []) {
    const id = String(w.id);
    const prev = byId.get(id);
    if (!prev || (w.coords?.length || 0) > (prev.coords?.length || 0)) {
      byId.set(id, w);
    }
  }
  return [...byId.values()];
}

export async function extractApproachesFromPbf(
  pbfPath,
  radars,
  { datasetVersion = null, overpassBbox = null, extraWays = [] } = {},
) {
  if (!pbfPath || !existsSync(pbfPath)) return [];
  const work = join(tmpdir(), `gaston-osm-${Date.now()}`);
  mkdirSync(work, { recursive: true });
  const geojsonPath = join(work, "highways.geojson");
  let bbox = null;
  if (radars.length) {
    const pad = 0.08; // ~9 km — keep approach legs + junctions
    bbox = {
      minLon: Math.min(...radars.map((r) => r.lon)) - pad,
      minLat: Math.min(...radars.map((r) => r.lat)) - pad,
      maxLon: Math.max(...radars.map((r) => r.lon)) + pad,
      maxLat: Math.max(...radars.map((r) => r.lat)) + pad,
    };
  }
  const converted = pbfToHighwayGeoJson(pbfPath, geojsonPath, { bbox });
  if (!converted.ok) {
    throw new Error(converted.error);
  }
  const geoText = readFileSync(geojsonPath, "utf8");
  let ways = waysFromHighwayGeoJson(geoText);

  if (overpassBbox) {
    try {
      const oj = await fetchOverpassDrivableGeoJson(overpassBbox);
      const ow = waysFromHighwayGeoJson(oj);
      ways = mergeWaysById(ways, ow);
      console.log(
        JSON.stringify({
          event: "overpass_drivable_merged",
          overpass_ways: ow.length,
          total_ways: ways.length,
        }),
      );
    } catch (err) {
      console.warn(
        JSON.stringify({
          event: "overpass_drivable_skip",
          error: String(err?.message || err),
        }),
      );
    }
  }
  if (extraWays?.length) {
    ways = mergeWaysById(ways, extraWays);
  }

  let enforcements = [];
  let nodes = null;
  const enfXml = join(work, "enforcement.osm");
  const enf = pbfToEnforcementXml(pbfPath, enfXml, { bbox });
  if (enf.ok && existsSync(enfXml)) {
    const xml = readFileSync(enfXml, "utf8");
    enforcements = parseOsmEnforcementRelations(xml);
    nodes = parseOsmNodes(xml);
  } else if (!enf.ok) {
    console.warn(JSON.stringify({ event: "enforcement_extract_skip", error: enf.error }));
  }

  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion: datasetVersion || new Date().toISOString().slice(0, 10),
    featureIdOf: (chain) => `way/${chain.wayIds[0]}+${chain.wayIds.length}`,
    enforcements,
    nodes,
  });
}

/** Built-in micro fixture: one primary road near a Nancy-ish point. */
export function sampleOsmFixtureXml() {
  return `<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6">
  <node id="1" lat="48.692" lon="6.180"/>
  <node id="2" lat="48.693" lon="6.182"/>
  <node id="3" lat="48.694" lon="6.184"/>
  <node id="4" lat="48.695" lon="6.186"/>
  <way id="100">
    <nd ref="1"/><nd ref="2"/><nd ref="3"/><nd ref="4"/>
    <tag k="highway" v="primary"/>
    <tag k="name" v="Avenue Foch"/>
    <tag k="ref" v="D400"/>
    <tag k="maxspeed" v="50"/>
    <tag k="oneway" v="no"/>
  </way>
</osm>`;
}

export function writeFixtureFile(path) {
  writeFileSync(path, sampleOsmFixtureXml(), "utf8");
  return path;
}

export { bearingDeltaDeg };
