/**
 * Geofabrik pipeline regions for admin UI (FR 22+DOM + LU).
 * Keep in sync with backend/scripts/tiles/regions.mjs.
 */
export const PIPELINE_REGIONS = [
  { key: "alsace", country: "FR", label: "Alsace" },
  { key: "aquitaine", country: "FR", label: "Aquitaine" },
  { key: "auvergne", country: "FR", label: "Auvergne" },
  { key: "basse-normandie", country: "FR", label: "Basse-Normandie" },
  { key: "bourgogne", country: "FR", label: "Bourgogne" },
  { key: "bretagne", country: "FR", label: "Bretagne" },
  { key: "centre", country: "FR", label: "Centre" },
  { key: "champagne-ardenne", country: "FR", label: "Champagne-Ardenne" },
  { key: "corse", country: "FR", label: "Corse" },
  { key: "franche-comte", country: "FR", label: "Franche-Comté" },
  { key: "guadeloupe", country: "FR", label: "Guadeloupe" },
  { key: "guyane", country: "FR", label: "Guyane" },
  { key: "haute-normandie", country: "FR", label: "Haute-Normandie" },
  { key: "ile-de-france", country: "FR", label: "Île-de-France" },
  { key: "languedoc-roussillon", country: "FR", label: "Languedoc-Roussillon" },
  { key: "limousin", country: "FR", label: "Limousin" },
  { key: "lorraine", country: "FR", label: "Lorraine" },
  { key: "martinique", country: "FR", label: "Martinique" },
  { key: "midi-pyrenees", country: "FR", label: "Midi-Pyrénées" },
  { key: "nord-pas-de-calais", country: "FR", label: "Nord-Pas-de-Calais" },
  { key: "pays-de-la-loire", country: "FR", label: "Pays de la Loire" },
  { key: "picardie", country: "FR", label: "Picardie" },
  { key: "poitou-charentes", country: "FR", label: "Poitou-Charentes" },
  { key: "provence-alpes-cote-d-azur", country: "FR", label: "PACA" },
  { key: "reunion", country: "FR", label: "Réunion" },
  { key: "rhone-alpes", country: "FR", label: "Rhône-Alpes" },
  { key: "luxembourg", country: "LU", label: "Luxembourg" },
];

export function regionsForCountry(code) {
  if (code === "all") return PIPELINE_REGIONS;
  return PIPELINE_REGIONS.filter((r) => r.country === code);
}
