/**
 * Provider-agnostic radar approach record (internal storage format).
 *
 * Geometry: LineString coordinates ordered in the driving direction toward the radar
 * (first vertex = furthest upstream, last vertex ≈ radar snap). Coordinates are [lon, lat].
 */

import { encodeGeohash } from "./geohash.mjs";

export const PROVIDERS = Object.freeze({
  OSM: "osm",
  OVERTURE: "overture",
  IGN: "ign",
});

export const ATTRIBUTION = Object.freeze({
  osm: "© OpenStreetMap contributors",
  overture: "© Overture Maps Foundation / © OpenStreetMap contributors",
  ign: "© IGN — BD TOPO®",
});

/**
 * @typedef {object} RadarApproach
 * @property {string} id
 * @property {string} radar_id
 * @property {string} provider
 * @property {string} provider_feature_id
 * @property {string|null} road_class
 * @property {string|null} name
 * @property {string|null} ref
 * @property {number|null} maxspeed
 * @property {number|null} oneway  1 = oneway, 0 = bidirectional, -1 = reverse
 * @property {string} direction  toward_radar | away | both
 * @property {number|null} approach_bearing_deg  inbound bearing (0=north)
 * @property {number|null} distance_m
 * @property {Array<[number, number]>} coordinates  [lon, lat] toward radar
 * @property {number} radar_lat
 * @property {number} radar_lon
 * @property {string|null} dataset_version
 * @property {string} attribution
 * @property {string} updated_at
 */

/** Normalize OSM / Overture / IGN class tags into a short shared vocabulary. */
export function normalizeRoadClass(raw) {
  if (raw == null || raw === "") return null;
  const t = String(raw).trim().toLowerCase();
  const map = {
    motorway: "motorway",
    motorway_link: "motorway_link",
    trunk: "trunk",
    trunk_link: "trunk_link",
    primary: "primary",
    primary_link: "primary_link",
    secondary: "secondary",
    secondary_link: "secondary_link",
    tertiary: "tertiary",
    tertiary_link: "tertiary_link",
    unclassified: "unclassified",
    residential: "residential",
    living_street: "living_street",
    service: "service",
    // Overture class enum → OSM-like
    highway: "motorway",
    freeway: "motorway",
    major: "primary",
    minor: "secondary",
    local: "residential",
    pedestrian: "living_street",
  };
  return map[t] ?? t;
}

export function approachId({
  provider,
  radarId,
  featureId,
  direction = "toward_radar",
  bearingDeg = null,
}) {
  const bearingPart =
    bearingDeg != null && Number.isFinite(Number(bearingDeg))
      ? `:b${Math.round(Number(bearingDeg))}`
      : "";
  return `${provider}:${radarId}:${featureId}:${direction}${bearingPart}`;
}

/**
 * Build a validated RadarApproach row ready for D1 / NDJSON.
 * @returns {RadarApproach}
 */
export function buildApproach(input) {
  const provider = String(input.provider || "").trim();
  if (!provider) throw new Error("provider required");
  const radarId = String(input.radar_id || "").trim();
  if (!radarId) throw new Error("radar_id required");
  const featureId = String(input.provider_feature_id || "").trim();
  if (!featureId) throw new Error("provider_feature_id required");
  const coords = Array.isArray(input.coordinates) ? input.coordinates : [];
  if (coords.length < 2) throw new Error("coordinates need ≥2 [lon,lat] points");
  for (const c of coords) {
    if (!Array.isArray(c) || c.length < 2 || !Number.isFinite(c[0]) || !Number.isFinite(c[1])) {
      throw new Error("invalid coordinate");
    }
  }
  const radarLat = Number(input.radar_lat);
  const radarLon = Number(input.radar_lon);
  if (!Number.isFinite(radarLat) || !Number.isFinite(radarLon)) {
    throw new Error("radar_lat/lon required");
  }
  const direction = input.direction || "toward_radar";
  const approachBearingDeg = Number.isFinite(Number(input.approach_bearing_deg))
    ? Number(input.approach_bearing_deg)
    : null;
  const attribution =
    input.attribution || ATTRIBUTION[provider] || `© ${provider}`;
  const updatedAt = input.updated_at || new Date().toISOString();
  const id =
    input.id ||
    approachId({
      provider,
      radarId,
      featureId,
      direction,
      bearingDeg: approachBearingDeg,
    });

  return {
    id,
    radar_id: radarId,
    provider,
    provider_feature_id: featureId,
    road_class: normalizeRoadClass(input.road_class),
    name: input.name ?? null,
    ref: input.ref ?? null,
    maxspeed: Number.isFinite(Number(input.maxspeed))
      ? Math.round(Number(input.maxspeed))
      : null,
    oneway:
      input.oneway == null || input.oneway === ""
        ? null
        : Number(input.oneway),
    direction,
    approach_bearing_deg: approachBearingDeg,
    distance_m: Number.isFinite(Number(input.distance_m))
      ? Number(input.distance_m)
      : null,
    coordinates: coords.map((c) => [Number(c[0]), Number(c[1])]),
    radar_lat: radarLat,
    radar_lon: radarLon,
    dataset_version: input.dataset_version ?? null,
    attribution,
    updated_at: updatedAt,
    provenance: Array.isArray(input.provenance)
      ? input.provenance
      : [
          {
            provider,
            external_id: featureId,
            dataset_version: input.dataset_version ?? null,
            imported_at: updatedAt,
          },
        ],
  };
}

export function approachToSqlRow(approach) {
  const cell = encodeGeohash(approach.radar_lat, approach.radar_lon, 5);
  return {
    id: approach.id,
    radar_id: approach.radar_id,
    provider: approach.provider,
    provider_feature_id: approach.provider_feature_id,
    road_class: approach.road_class,
    name: approach.name,
    ref: approach.ref,
    maxspeed: approach.maxspeed,
    oneway: approach.oneway,
    direction: approach.direction,
    approach_bearing_deg: approach.approach_bearing_deg,
    distance_m: approach.distance_m,
    geom_json: JSON.stringify(approach.coordinates),
    cell,
    radar_lat: approach.radar_lat,
    radar_lon: approach.radar_lon,
    dataset_version: approach.dataset_version,
    attribution: approach.attribution,
    updated_at: approach.updated_at,
    provenance_json: JSON.stringify(approach.provenance || []),
  };
}

export const APPROACH_COLUMNS = [
  "id",
  "radar_id",
  "provider",
  "provider_feature_id",
  "road_class",
  "name",
  "ref",
  "maxspeed",
  "oneway",
  "direction",
  "approach_bearing_deg",
  "distance_m",
  "geom_json",
  "cell",
  "radar_lat",
  "radar_lon",
  "dataset_version",
  "attribution",
  "updated_at",
  "provenance_json",
];

/** Upstream corridor length (m) by road class — mirrors app DangerZoneDistances order of magnitude. */
export function defaultUpstreamMeters(roadClass) {
  const c = normalizeRoadClass(roadClass) || "";
  if (c.startsWith("motorway") || c.startsWith("trunk")) return 4000;
  if (c === "primary" || c === "secondary") return 2000;
  if (c === "residential" || c === "living_street" || c === "service") return 500;
  return 1500;
}
