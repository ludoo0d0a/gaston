/**
 * Display helpers for radar VMA / maxspeed.
 * Unknown speeds render as "-" (compact) or "- km/h" — never "NA" / "N/A" / "?".
 * Display-only: does not mutate stored or API values.
 */

/** @param {unknown} value */
export function isUnknownSpeed(value) {
  if (value == null) return true;
  const s = String(value).trim();
  if (s === "") return true;
  if (s === "?") return true;
  if (/^n\/?a$/i.test(s)) return true;
  return false;
}

/** Compact badge label without unit: "90" or "-". */
export function formatSpeedCompact(value) {
  if (isUnknownSpeed(value)) return "-";
  return String(value).trim();
}

/** Label with unit: "90 km/h" or "- km/h". */
export function formatSpeedKmH(value) {
  if (isUnknownSpeed(value)) return "- km/h";
  return `${String(value).trim()} km/h`;
}
