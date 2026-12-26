/**
 * Human-readable radar category — mirrors scripts/ingest/lib/radarCategory.mjs
 * Keep both in sync (Worker cannot import ingest scripts).
 */

export type RadarCategory = {
  id: string;
  label: string;
  color: string;
  icon: string;
};

export const CATEGORIES: Record<string, RadarCategory> = {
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

export function radarCategory(input: {
  type?: string | null;
  vma?: number | null;
  roadClass?: string | null;
  country?: string | null;
  source?: string | null;
}): RadarCategory {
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
  }

  if (t === "ETT" || t === "ETF" || t.includes("FIXE")) {
    return CATEGORIES.fixe;
  }

  return CATEGORIES.fixe;
}

export function categoryLegend(): RadarCategory[] {
  return Object.values(CATEGORIES);
}

export type RadarAddress = {
  street: string | null;
  housenumber: string | null;
  postcode: string | null;
  city: string | null;
  department: string | null;
  label: string | null;
  geocoded_at?: string;
  provider?: string;
};

export function parseAddress(props: Record<string, unknown>): RadarAddress | null {
  const raw = props.address;
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const a = raw as Record<string, unknown>;
  if (!a.street && !a.city && !a.label && !a.postcode) return null;
  return {
    street: typeof a.street === "string" ? a.street : null,
    housenumber: typeof a.housenumber === "string" ? a.housenumber : null,
    postcode: typeof a.postcode === "string" ? a.postcode : null,
    city: typeof a.city === "string" ? a.city : null,
    department: typeof a.department === "string" ? a.department : null,
    label: typeof a.label === "string" ? a.label : null,
    geocoded_at: typeof a.geocoded_at === "string" ? a.geocoded_at : undefined,
    provider: typeof a.provider === "string" ? a.provider : undefined,
  };
}

export function formatAddressLine(addr: RadarAddress | null): string | null {
  if (!addr) return null;
  if (addr.label) return addr.label;
  const line = [
    [addr.housenumber, addr.street].filter(Boolean).join(" "),
    [addr.postcode, addr.city].filter(Boolean).join(" "),
    addr.department,
  ]
    .filter(Boolean)
    .join(", ");
  return line || null;
}
