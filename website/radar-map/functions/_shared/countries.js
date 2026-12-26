/**
 * Country registry for radar admin + seed/approach dispatch.
 * Add a country = one entry here (UI + API pick it up via GET /api/admin).
 *
 * @typedef {{
 *   code: string,
 *   label: string,
 *   flag: string,
 *   seedWorkflow: string,
 *   seedName: string,
 *   geofabrikRegion: string,
 *   bbox: { min_lat: number, min_lon: number, max_lat: number, max_lon: number },
 *   sourceHint?: string,
 * }} CountryConfig
 */

/** @type {CountryConfig[]} */
export const COUNTRIES = [
  {
    code: "FR",
    label: "France",
    flag: "🇫🇷",
    seedWorkflow: "radars-seed-france.yml",
    seedName: "Radars seed France",
    // Expands to all 22 Geofabrik FR régions in radar-approaches-osm.yml
    geofabrikRegion: "france",
    bbox: {
      min_lat: 41.3,
      min_lon: -5.2,
      max_lat: 51.2,
      max_lon: 9.7,
    },
    sourceHint: "data.gouv",
  },
  {
    code: "LU",
    label: "Luxembourg",
    flag: "🇱🇺",
    seedWorkflow: "radars-seed-luxembourg.yml",
    seedName: "Radars seed Luxembourg",
    geofabrikRegion: "luxembourg",
    bbox: {
      min_lat: 49.44,
      min_lon: 5.7,
      max_lat: 50.19,
      max_lon: 6.53,
    },
    sourceHint: "PCH + OSM",
  },
];

/** Synthetic option for multi-country actions. */
export const ALL_COUNTRIES = {
  code: "all",
  label: "Tous les pays",
  flag: "🌍",
};

export function countryCodes() {
  return COUNTRIES.map((c) => c.code);
}

export function getCountry(code) {
  return COUNTRIES.find((c) => c.code === code) || null;
}

/** Resolve FR / LU / all → list of country codes. */
export function expandCountrySelection(selection) {
  if (selection === "all") return countryCodes();
  if (getCountry(selection)) return [selection];
  return null;
}

/** Public list for the admin UI (no secrets). */
export function countriesForUi() {
  return {
    countries: COUNTRIES.map((c) => ({
      code: c.code,
      label: c.label,
      flag: c.flag,
      sourceHint: c.sourceHint || "",
      geofabrikRegion: c.geofabrikRegion,
    })),
    all: ALL_COUNTRIES,
  };
}
