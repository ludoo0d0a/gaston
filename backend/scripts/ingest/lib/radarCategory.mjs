/**
 * Human-readable radar category from source type codes + road/VMA context.
 *
 * FR data.gouv codes (liste des radars fixes):
 *   ETF  → fixe classique
 *   ETD  → discriminant
 *   ETT  → fixe nouvelle génération
 *   ETU  → urbain
 *   ETVM → tronçon / vitesse moyenne
 *   ETFR → feu rouge
 *   ETPN → passage à niveau
 */

/** @typedef {{ id: string, label: string, color: string, icon: string }} RadarCategory */

/** @type {Record<string, RadarCategory>} */
export const CATEGORIES = {
  feu_rouge: {
    id: "feu_rouge",
    label: "Radar feu rouge",
    color: "#c62828",
    icon: "traffic-light",
  },
  passage_niveau: {
    id: "passage_niveau",
    label: "Radar passage à niveau",
    color: "#6d4c41",
    icon: "rail",
  },
  troncon: {
    id: "troncon",
    label: "Radar tronçon (vitesse moyenne)",
    color: "#6a1b9a",
    icon: "stretch",
  },
  discriminant: {
    id: "discriminant",
    label: "Radar discriminant",
    color: "#4527a0",
    icon: "truck",
  },
  travaux: {
    id: "travaux",
    label: "Radar travaux / chantier",
    color: "#ef6c00",
    icon: "cone",
  },
  autoroute: {
    id: "autoroute",
    label: "Radar autoroute",
    color: "#1565c0",
    icon: "motorway",
  },
  ville: {
    id: "ville",
    label: "Radar ville",
    color: "#00838f",
    icon: "city",
  },
  mobile: {
    id: "mobile",
    label: "Radar mobile / autonome",
    color: "#546e7a",
    icon: "van",
  },
  fixe: {
    id: "fixe",
    label: "Radar fixe",
    color: "#b71c1c",
    icon: "camera",
  },
};

const MOTORWAY = new Set(["motorway", "motorway_link", "trunk", "trunk_link"]);

/**
 * @param {{
 *   type?: string|null,
 *   vma?: number|null,
 *   roadClass?: string|null,
 *   country?: string|null,
 *   source?: string|null,
 * }} input
 * @returns {RadarCategory}
 */
export function radarCategory(input = {}) {
  const raw = String(input.type || "").trim();
  const t = raw.toUpperCase();
  const vma =
    input.vma != null && Number.isFinite(Number(input.vma))
      ? Number(input.vma)
      : null;
  const road = String(input.roadClass || "").toLowerCase();

  if (
    t.includes("FEU") ||
    t === "ETFR" ||
    t.includes("ETFR") ||
    t.includes("RED_LIGHT")
  ) {
    return CATEGORIES.feu_rouge;
  }
  if (t.includes("ETPN") || t.includes("PASSAGE") || t.includes("LEVEL_CROSSING")) {
    return CATEGORIES.passage_niveau;
  }
  if (
    t.includes("ETVM") ||
    t.includes("TRONCON") ||
    t.includes("TRONÇON") ||
    t.includes("AVERAGE") ||
    t.includes("SECTION")
  ) {
    return CATEGORIES.troncon;
  }
  if (t.includes("ETD") || t.includes("DISCRIMINANT")) {
    return CATEGORIES.discriminant;
  }
  if (t.includes("CHANTIER") || t.includes("TRAVAUX") || t.includes("WORKS")) {
    return CATEGORIES.travaux;
  }
  if (t.includes("MOBILE") || t.includes("AUTONOME") || t.includes("ITINERANT")) {
    return CATEGORIES.mobile;
  }

  // Urban / motorway context for generic speed types (ETF, ETT, ETU, FIXE, …)
  const isSpeedish =
    !t ||
    t === "ETF" ||
    t === "ETT" ||
    t === "ETU" ||
    t === "FIXE" ||
    t.includes("VITESSE") ||
    t.includes("SPEED") ||
    t.includes("FIXE");

  if (isSpeedish) {
    if (t === "ETU" || (vma != null && vma > 0 && vma <= 50)) {
      return CATEGORIES.ville;
    }
    if (MOTORWAY.has(road) || (vma != null && vma >= 110)) {
      return CATEGORIES.autoroute;
    }
    if (t === "ETU") return CATEGORIES.ville;
  }

  if (t === "ETT" || t === "ETF" || t.includes("FIXE")) {
    return CATEGORIES.fixe;
  }

  return CATEGORIES.fixe;
}

/** Compact legend entries for the map UI. */
export function categoryLegend() {
  return Object.values(CATEGORIES).map((c) => ({
    id: c.id,
    label: c.label,
    color: c.color,
    icon: c.icon,
  }));
}
