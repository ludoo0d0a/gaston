/**
 * Fuel brand normalization aligned with Gaston BrandRegistry / BrandHelper keys.
 * Never invents brands — returns null when no known enseigne matches.
 */

/** lookup key (normalized) → display name expected by Android logos / Mes enseignes. */
export const BRAND_NAMES = {
  total: "Total",
  totalenergies: "Total",
  bp: "BP",
  shell: "Shell",
  esso: "Esso",
  "esso express": "Esso",
  eni: "Eni",
  repsol: "Repsol",
  omv: "OMV",
  avia: "AVIA",
  q8: "Q8",
  agip: "Agip",
  carrefour: "Carrefour",
  leclerc: "Leclerc",
  "e.leclerc": "Leclerc",
  auchan: "Auchan",
  intermarche: "Intermarché",
  casino: "Casino",
  superu: "Super U",
  "systeme u": "Système U",
  "cooperative u": "Coopérative U",
  rel: "REL",
  "rel.metz": "REL",
  "circle k": "Circle K",
  eurogarages: "Euro Garages",
  aral: "Aral",
  jet: "Jet",
  elf: "Elf",
  spar: "SPAR",
  gulf: "Gulf",
  monoprix: "Monoprix",
  dyneff: "Dyneff",
  lidl: "Lidl",
  match: "Match",
  "supermarche match": "Supermarché Match",
  indigo: "Indigo",
};

const GENERIC_BRANDS = new Set([
  "station",
  "independant",
  "independant (gms)",
  "sans enseigne",
  "autoroute",
  "route",
  "independant gms",
]);

export function normalizeLookupKey(raw) {
  if (raw == null) return "";
  let out = String(raw).trim().toLowerCase();
  out = out
    .normalize("NFD")
    .replace(/\p{M}/gu, "")
    .replace(/œ/g, "oe")
    .replace(/æ/g, "ae");
  out = out.replace(/\s+/g, " ").trim();

  if (
    out.includes("systeme u") ||
    out.includes("super u") ||
    out.includes("hyper u") ||
    out.includes("u express") ||
    out.includes("station u")
  ) {
    return "superu";
  }
  if (out.includes("intermarche")) return "intermarche";
  if (out.includes("casino")) return "casino";
  if (out.includes("indigo")) return "indigo";
  if (out.includes("total") && out.includes("access")) return "totalenergies";
  if (out.includes("esso") && out.includes("express")) return "esso express";
  if (out.includes("e.leclerc") || out.includes("e leclerc")) return "leclerc";
  if (out.includes("leclerc")) return "leclerc";
  if (out.includes("carrefour")) return "carrefour";
  if (out.includes("auchan")) return "auchan";
  if (out.includes("totalenergies") || out.includes("total energies")) {
    return "totalenergies";
  }
  if (out.includes("total")) return "totalenergies";
  return out.replace(/\. /g, ".").trim();
}

/**
 * Resolve a known Gaston brand display name from brand and/or name/address text.
 * @returns {string|null}
 */
export function findBrand(name, brand) {
  const normalizedBrand = brand ? normalizeLookupKey(brand) : "";

  if (normalizedBrand) {
    const keys = Object.keys(BRAND_NAMES).sort((a, b) => b.length - a.length);
    const key = keys.find(
      (k) => normalizedBrand === k || normalizedBrand.includes(k),
    );
    if (key) return BRAND_NAMES[key];
  }

  if (name) {
    const normalizedName = normalizeLookupKey(name);
    const keys = Object.keys(BRAND_NAMES).sort((a, b) => b.length - a.length);
    const key = keys.find((k) => normalizedName.includes(k));
    if (key) return BRAND_NAMES[key];
  }

  if (normalizedBrand && !GENERIC_BRANDS.has(normalizedBrand)) {
    return String(brand).trim() || null;
  }
  return null;
}

export function isGenericBrand(brand) {
  if (brand == null || !String(brand).trim()) return true;
  return GENERIC_BRANDS.has(normalizeLookupKey(brand));
}
