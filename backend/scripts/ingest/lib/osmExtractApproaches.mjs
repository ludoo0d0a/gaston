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

export function geofabrikUrl(relativePath) {
  return `${GEOFABRIK_BASE}/${relativePath}`;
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

/**
 * Chain ways that share endpoint nodes, starting from the seed under the radar.
 *
 * Continuity (strict, until owner picks a richer policy):
 * - seed has ref  → only ways with the same ref
 * - else seed has name → only ways with the same name
 * - else → no chaining (seed way only) — avoids urban block loops
 *
 * Does NOT follow unnamed/unref'd side streets when the seed has a ref/name.
 */
export function chainWaysFromSeed(ways, seed, { maxWays = 40 } = {}) {
  const byEnd = new Map();
  for (const w of ways) {
    if (!DRIVABLE.has(w.tags?.highway)) continue;
    const a = w.nds[0];
    const b = w.nds[w.nds.length - 1];
    if (!byEnd.has(a)) byEnd.set(a, []);
    if (!byEnd.has(b)) byEnd.set(b, []);
    byEnd.get(a).push({ w, at: "start" });
    byEnd.get(b).push({ w, at: "end" });
  }

  const seedRef = normalizeRef(seed.tags.ref);
  const seedName = normalizeRoadName(seed.tags.name || seed.tags["name:fr"]);
  const used = new Set([seed.id]);
  let nds = [...seed.nds];
  let coords = seed.coords.map((c) => [...c]);
  const wayIds = [seed.id];

  const canUse = (w) => {
    if (used.has(w.id)) return false;
    if (!DRIVABLE.has(w.tags?.highway)) return false;
    if (seedRef) {
      return normalizeRef(w.tags.ref) === seedRef;
    }
    if (seedName) {
      return (
        normalizeRoadName(w.tags.name || w.tags["name:fr"]) === seedName
      );
    }
    // No ref/name on seed: do not invent continuity across junctions.
    return false;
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
    // Returns coords to append (excluding shared tip) and the outbound bearing of first step.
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
      // When growing backward we prepend; first step is from current start toward new first.
    }
    if (addCoords.length === 0) return null;
    return addCoords;
  };

  const grow = (forward) => {
    let changed = true;
    while (changed && wayIds.length < maxWays) {
      changed = false;
      const tip = forward ? nds[nds.length - 1] : nds[0];
      const incoming = tipBearing(forward);
      const candidates = (byEnd.get(tip) || []).filter((c) => canUse(c.w));
      if (candidates.length === 0) return;

      const scored = [];
      for (const c of candidates) {
        const add = appendOrientation(c.w, c.at, forward);
        if (!add || add.length === 0) continue;
        const tipCoord = forward ? coords[coords.length - 1] : coords[0];
        const nextCoord = forward ? add[0] : add[add.length - 1];
        const outB = bearingDeg(tipCoord[0], tipCoord[1], nextCoord[0], nextCoord[1]);
        const turn =
          incoming == null ? 0 : bearingDeltaDeg(incoming, outB);
        // Reject U-turns / dual-carriageway flips.
        if (turn > 60) continue;
        const classPenalty = c.w.tags.highway === seed.tags.highway ? 0 : 10;
        const onewayPenalty =
          seed.tags.oneway || c.w.tags.oneway ? 0 : c.w.tags.oneway ? 5 : 0;
        scored.push({ c, turn, score: turn + classPenalty + onewayPenalty, add });
      }
      if (scored.length === 0) return;
      scored.sort((a, b) => a.score - b.score);
      const best = scored[0];
      const { w, at } = best.c;
      used.add(w.id);
      wayIds.push(w.id);
      if (forward) {
        if (at === "start") {
          nds = nds.concat(w.nds.slice(1));
          coords = coords.concat(w.coords.slice(1).map((c) => [...c]));
        } else {
          nds = nds.concat([...w.nds].reverse().slice(1));
          coords = coords.concat(
            [...w.coords].reverse().slice(1).map((c) => [...c]),
          );
        }
      } else if (at === "end") {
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
      changed = true;
    }
  };

  grow(true);
  grow(false);
  return { coords, wayIds, tags: seed.tags };
}

function normalizeRef(ref) {
  if (!ref) return null;
  return String(ref).replace(/\s+/g, "").toUpperCase();
}

/**
 * Parse OSM XML and extract approaches for radars.
 * @param {Array<{id,lat,lon,bidirectional?:boolean}>} radars
 */
export function extractApproachesFromOsmXml(xmlText, radars, { datasetVersion = null } = {}) {
  const ways = parseOsmWays(xmlText);
  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion,
    featureIdOf: (chain) => `way/${chain.wayIds[0]}+${chain.wayIds.length}`,
  });
}

export function matchWaysToRadars(ways, radars, { provider, datasetVersion, featureIdOf }) {
  const now = new Date().toISOString();
  const out = [];
  const SNAP_M = 80;
  const drivables = ways.filter((w) => DRIVABLE.has(w.tags?.highway));

  for (const radar of radars) {
    const candidates = [];
    for (const way of drivables) {
      const dist = minDistToPolylineM(way.coords, radar.lat, radar.lon);
      if (dist > SNAP_M) continue;
      candidates.push({
        way,
        dist,
        score: snapScore(dist, way.tags.highway),
      });
    }
    candidates.sort((a, b) => a.score - b.score || a.dist - b.dist);
    if (candidates.length === 0) continue;

    const seed = candidates[0].way;
    const chain = chainWaysFromSeed(drivables, seed);
    const roadClass = chain.tags.highway || chain.tags.class || null;
    const maxM = defaultUpstreamMeters(roadClass);
    const legs = splitApproachesAtRadar(chain.coords, radar.lat, radar.lon, maxM);
    if (legs.length === 0) continue;

    const onewayTag = chain.tags.oneway;
    let oneway = null;
    if (onewayTag === "yes" || onewayTag === "1" || onewayTag === "true") oneway = 1;
    else if (onewayTag === "-1") oneway = -1;
    else if (onewayTag === "no" || onewayTag === "0") oneway = 0;

    const bidirectional =
      radar.bidirectional === true ||
      (radar.bidirectional !== false && oneway !== 1 && oneway !== -1 && legs.length >= 2);

    const selected = bidirectional
      ? legs
      : [pickPrimaryLeg(legs, radar)];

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
  return out;
}

function pickPrimaryLeg(legs, radar) {
  if (legs.length === 1) return legs[0];
  // Prefer the longer inbound approach (more useful corridor).
  return [...legs].sort((a, b) => b.distance_m - a.distance_m)[0];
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

export function extractApproachesFromPbf(pbfPath, radars, { datasetVersion = null } = {}) {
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
  const text = readFileSync(geojsonPath, "utf8");
  const ways = waysFromHighwayGeoJson(text);
  return matchWaysToRadars(ways, radars, {
    provider: PROVIDERS.OSM,
    datasetVersion: datasetVersion || new Date().toISOString().slice(0, 10),
    featureIdOf: (chain) => `way/${chain.wayIds[0]}+${chain.wayIds.length}`,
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
