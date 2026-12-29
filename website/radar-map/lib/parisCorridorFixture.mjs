/**
 * Demo radar-map payload around central Paris with realistic CURVED approach
 * polylines (street-aligned vertices). Corridors are produced with the real
 * bufferApproachPath — never hand-drawn polygons or discs.
 *
 * One radar (`demo_nopath`) has no approach → pin only.
 */

import { corridorsForApproaches } from "./dangerCorridor.js";

/** Sample points along Blvd de Sébastopol → Jacques Bonsergent (curved northbound). */
const SEBASTOPOL_CURVE = [
  [2.34955, 48.86355], // near Réaumur-Sébastopol
  [2.35035, 48.8651],
  [2.35115, 48.8667],
  [2.35185, 48.86815],
  [2.3524, 48.8694],
  [2.3529, 48.87055], // toward Jacques Bonsergent
];

/** Rue Beaubourg / Centre Pompidou approach — slight bend. */
const BEAUBOURG_CURVE = [
  [2.3512, 48.8578], // near Hôtel de Ville / Rivoli
  [2.3516, 48.8586],
  [2.3521, 48.8594],
  [2.35255, 48.86015],
  [2.3529, 48.86085], // Pompidou / Beaubourg
];

/** Quai / Pont Neuf left-bank curve (one-way sense toward the pin). */
const PONT_NEUF_CURVE = [
  [2.3448, 48.8532],
  [2.3439, 48.85385],
  [2.3431, 48.85445],
  [2.3424, 48.85495],
  [2.3418, 48.85535],
];

export function buildParisDemoFixture() {
  const radars = [
    {
      id: "demo_sebastopol",
      lat: 48.87055,
      lon: 2.3529,
      vma: 50,
      type: "fixe",
      country: "FR",
      source: "fixture",
      bidirectional: false,
      danger_radius_m: 300,
      category: { id: "fixe", label: "Fixe", color: "#c62828" },
      props: { commune: "Paris", dir: "Bd de Sébastopol" },
      address_label: "Boulevard de Sébastopol, Paris",
    },
    {
      id: "demo_beaubourg",
      lat: 48.86085,
      lon: 2.3529,
      vma: 30,
      type: "feu_rouge",
      country: "FR",
      source: "fixture",
      bidirectional: false,
      danger_radius_m: 200,
      category: { id: "feu_rouge", label: "Feu rouge", color: "#00838f" },
      props: { commune: "Paris", dir: "Rue Beaubourg" },
      address_label: "Rue Beaubourg, Paris",
    },
    {
      id: "demo_pont_neuf",
      lat: 48.85535,
      lon: 2.3418,
      vma: 50,
      type: "discriminant",
      country: "FR",
      source: "fixture",
      bidirectional: false,
      danger_radius_m: 250,
      category: {
        id: "discriminant",
        label: "Discriminant",
        color: "#6a1b9a",
      },
      props: { commune: "Paris", dir: "Quai du Louvre" },
      address_label: "Quai du Louvre, Paris",
    },
    {
      id: "demo_nopath",
      lat: 48.8642,
      lon: 2.3415,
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
    {
      id: "ap:demo_sebastopol:leg0",
      radar_id: "demo_sebastopol",
      coordinates: SEBASTOPOL_CURVE,
      distance_m: 820,
      approach_bearing_deg: 18,
      name: "Boulevard de Sébastopol",
      ref: "D001",
      road_class: "primary",
      provider: "fixture",
      attribution: "© fixture curved streets",
    },
    {
      id: "ap:demo_beaubourg:leg0",
      radar_id: "demo_beaubourg",
      coordinates: BEAUBOURG_CURVE,
      distance_m: 380,
      approach_bearing_deg: 12,
      name: "Rue Beaubourg",
      ref: "",
      road_class: "residential",
      provider: "fixture",
      attribution: "© fixture curved streets",
    },
    {
      id: "ap:demo_pont_neuf:leg0",
      radar_id: "demo_pont_neuf",
      coordinates: PONT_NEUF_CURVE,
      distance_m: 420,
      approach_bearing_deg: 300,
      name: "Quai du Louvre",
      ref: "",
      road_class: "secondary",
      provider: "fixture",
      attribution: "© fixture curved streets",
    },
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
      attribution: ["© OpenStreetMap contributors", "© fixture curved streets"],
      category_legend: [
        { id: "fixe", label: "Fixe", color: "#c62828" },
        { id: "feu_rouge", label: "Feu rouge", color: "#00838f" },
        { id: "discriminant", label: "Discriminant", color: "#6a1b9a" },
      ],
      dataset_version: "gas25-paris-curved-v1",
      source: "fixture",
      danger_zone_note:
        "danger zone = road corridor along approaches; not a disc",
    },
  };
}
