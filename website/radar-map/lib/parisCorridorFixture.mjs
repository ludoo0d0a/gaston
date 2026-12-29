/**
 * Demo radar-map payload around Châtelet / Beaubourg with REAL OpenStreetMap
 * way geometry (way IDs recorded in parisOsmWays.json). Corridors are produced
 * with bufferApproachPath — never hand-drawn polygons or discs.
 *
 * - Rue du Renard (way/20859602): clear bend, oneway
 * - Boulevard de Sébastopol (way/22715945): oneway approach
 * - Quai de Gesvres (way/284302748): oneway along the Seine
 * - demo_nopath: pin only (no approach)
 *
 * Approaches are ordered toward the radar tip (= last OSM node of the way for
 * oneway=yes traffic direction) so the corridor never extends past the tip
 * onto the opposite side.
 */

import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  bearingDeg,
  corridorsForApproaches,
  haversineM,
} from "./dangerCorridor.js";

const HERE = dirname(fileURLToPath(import.meta.url));
const OSM = JSON.parse(
  readFileSync(join(HERE, "parisOsmWays.json"), "utf8"),
);

const RENARD = OSM.ways["20859602"];
const SEBASTOPOL = OSM.ways["22715945"];
const GESVRES = OSM.ways["284302748"];

/** Approach = OSM node order (oneway traffic) ending at the radar tip. */
function approachFromWay(way, radarId) {
  const coords = way.coordinates;
  const tip = coords[coords.length - 1];
  const prev = coords[coords.length - 2];
  let dist = 0;
  for (let i = 0; i < coords.length - 1; i++) {
    dist += haversineM(
      coords[i][0],
      coords[i][1],
      coords[i + 1][0],
      coords[i + 1][1],
    );
  }
  return {
    id: `ap:${radarId}:osm:${way.osm_way_id}`,
    radar_id: radarId,
    coordinates: coords.map((c) => [c[0], c[1]]),
    distance_m: Math.round(dist),
    approach_bearing_deg: Math.round(
      bearingDeg(prev[1], prev[0], tip[1], tip[0]),
    ),
    name: way.name,
    ref: "",
    road_class: way.highway,
    oneway: way.oneway === "yes",
    provider: "osm",
    provider_feature_id: `way/${way.osm_way_id}`,
    attribution: way.attribution,
    osm_way_id: way.osm_way_id,
  };
}

function radarAtWayTip(way, id, extra) {
  const tip = way.coordinates[way.coordinates.length - 1];
  return {
    id,
    lat: tip[1],
    lon: tip[0],
    bidirectional: false,
    danger_radius_m: 300,
    country: "FR",
    source: "fixture",
    props: { commune: "Paris", dir: way.name, osm_way_id: way.osm_way_id },
    address_label: `${way.name}, Paris (OSM way/${way.osm_way_id})`,
    ...extra,
  };
}

export function buildParisDemoFixture() {
  const radars = [
    radarAtWayTip(SEBASTOPOL, "demo_sebastopol", {
      vma: 50,
      type: "fixe",
      category: { id: "fixe", label: "Fixe", color: "#c62828" },
    }),
    radarAtWayTip(RENARD, "demo_renard", {
      vma: 30,
      type: "feu_rouge",
      category: { id: "feu_rouge", label: "Feu rouge", color: "#00838f" },
    }),
    radarAtWayTip(GESVRES, "demo_gesvres", {
      vma: 50,
      type: "discriminant",
      category: {
        id: "discriminant",
        label: "Discriminant",
        color: "#6a1b9a",
      },
    }),
    {
      id: "demo_nopath",
      // Near Les Halles, no approach attached.
      lat: 48.8622,
      lon: 2.3461,
      vma: 50,
      type: "fixe",
      country: "FR",
      source: "fixture",
      bidirectional: false,
      danger_radius_m: 400,
      category: { id: "fixe", label: "Fixe", color: "#c62828" },
      props: { commune: "Paris", dir: "sans tracé" },
      address_label: "Sans tracé routier (démo)",
    },
  ];

  const approaches = [
    approachFromWay(SEBASTOPOL, "demo_sebastopol"),
    approachFromWay(RENARD, "demo_renard"),
    approachFromWay(GESVRES, "demo_gesvres"),
  ];

  const danger_corridors = corridorsForApproaches(approaches);

  return {
    radars,
    approaches,
    danger_corridors,
    meta: {
      count_radars: radars.length,
      count_approaches: approaches.length,
      limit: 200,
      limited: false,
      total_candidates: radars.length,
      attribution: ["© OpenStreetMap contributors"],
      category_legend: [
        { id: "fixe", label: "Fixe", color: "#c62828" },
        { id: "feu_rouge", label: "Feu rouge", color: "#00838f" },
        { id: "discriminant", label: "Discriminant", color: "#6a1b9a" },
      ],
      dataset_version: "gas25-paris-osm-ways-v2",
      source: "fixture",
      osm_ways: [
        RENARD.osm_way_id,
        SEBASTOPOL.osm_way_id,
        GESVRES.osm_way_id,
      ],
      danger_zone_note:
        "danger zone = road corridor along OSM approaches; not a disc",
    },
  };
}
