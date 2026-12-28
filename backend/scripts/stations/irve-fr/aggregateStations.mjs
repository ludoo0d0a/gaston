/**
 * Aggregate QualiCharge / Gireve charge-point CSV rows into 1 station record each.
 * Prefer id_station_itinerance; fall back to rounded lat/lon grid for orphan PDCs.
 */
import { col, headerIndex, parseCsv, parseCoordonneesXy } from "../../ingest/lib/csv.mjs";

const CONNECTOR_FLAGS = [
  ["prise_type_2", "type_2"],
  ["prise_type_combo_ccs", "combo_ccs"],
  ["prise_type_chademo", "chademo"],
  ["prise_type_ef", "ef"],
  ["prise_type_autre", "autre"],
];

function truthyFlag(v) {
  if (v == null) return false;
  const t = String(v).trim().toLowerCase();
  return t === "true" || t === "1" || t === "oui" || t === "yes";
}

function parsePower(v) {
  if (v == null) return null;
  const n = Number(String(v).replace(",", "."));
  return Number.isFinite(n) && n > 0 ? n : null;
}

function powerTier(kw) {
  if (kw == null) return null;
  if (kw < 22) return "ac_slow";
  if (kw < 50) return "ac_fast";
  if (kw < 150) return "dc_fast";
  return "dc_ultra";
}

function connectorTypesFromRow(row, idx) {
  const out = [];
  for (const [colName, id] of CONNECTOR_FLAGS) {
    if (truthyFlag(col(row, idx, colName))) out.push(id);
  }
  return out;
}

/**
 * Parse IRVE static CSV into charge-point rows (one per PDC).
 * @param {string} csvText
 * @param {string} sourceId e.g. "qualicharge"
 */
export function parseChargePoints(csvText, sourceId = "qualicharge") {
  const parsed = parseCsv(csvText);
  const idx = headerIndex(parsed.header);
  const rows = [];
  for (const row of parsed.rows) {
    const pdc = col(row, idx, "id_pdc_itinerance");
    if (!pdc) continue;
    const xy = parseCoordonneesXy(col(row, idx, "coordonneesXY"));
    if (!xy) continue;
    const power =
      parsePower(col(row, idx, "puissance_nominale")) ??
      parsePower(col(row, idx, "puissance_maximale"));
    rows.push({
      pdcId: pdc,
      stationId: col(row, idx, "id_station_itinerance") || null,
      name: col(row, idx, "nom_station"),
      operator: col(row, idx, "nom_operateur"),
      brand: col(row, idx, "nom_enseigne"),
      address: col(row, idx, "adresse_station"),
      lat: xy.lat,
      lon: xy.lon,
      powerKw: power,
      connectors: connectorTypesFromRow(row, idx),
      implantation: col(row, idx, "implantation_station"),
      source: sourceId,
    });
  }
  return rows;
}

function stationKey(cp) {
  if (cp.stationId) return `sid:${cp.stationId}`;
  // ~11 m grid fallback for rows missing station id
  return `geo:${cp.lat.toFixed(4)},${cp.lon.toFixed(4)}`;
}

/**
 * Collapse charge points → one station (dedupe by station id / geo key).
 * @param {object[]} chargePoints
 * @param {{ source?: string, updatedAt?: string }} [opts]
 */
export function aggregateToStations(chargePoints, opts = {}) {
  const source = opts.source || "qualicharge";
  const updatedAt = opts.updatedAt || new Date().toISOString();
  /** @type {Map<string, object>} */
  const byKey = new Map();

  for (const cp of chargePoints) {
    if (!Number.isFinite(cp.lat) || !Number.isFinite(cp.lon)) continue;
    const key = stationKey(cp);
    let st = byKey.get(key);
    if (!st) {
      const id = cp.stationId
        ? `irve-fr:${cp.stationId}`
        : `irve-fr:geo:${cp.lat.toFixed(5)},${cp.lon.toFixed(5)}`;
      st = {
        id,
        stationId: cp.stationId || null,
        name: cp.name || cp.brand || "Station IRVE",
        operator: cp.operator || null,
        brand: cp.brand || null,
        address: cp.address || null,
        lat: cp.lat,
        lon: cp.lon,
        powerKwMax: cp.powerKw,
        powerTiers: new Set(),
        connectors: new Set(),
        pdcIds: new Set(),
        chargePointCount: 0,
        isOnHighway: false,
        sources: new Set(),
        updatedAt,
      };
      byKey.set(key, st);
    }
    st.chargePointCount += 1;
    st.pdcIds.add(cp.pdcId);
    if (cp.powerKw != null) {
      st.powerKwMax =
        st.powerKwMax == null ? cp.powerKw : Math.max(st.powerKwMax, cp.powerKw);
      const tier = powerTier(cp.powerKw);
      if (tier) st.powerTiers.add(tier);
    }
    for (const c of cp.connectors || []) st.connectors.add(c);
    if (cp.source) st.sources.add(cp.source);
    if (
      (cp.implantation && /autoroute/i.test(cp.implantation)) ||
      (cp.address && /autoroute/i.test(cp.address)) ||
      (cp.name && /autoroute/i.test(cp.name))
    ) {
      st.isOnHighway = true;
    }
    // Prefer named station / operator / address when earlier row was sparse
    if ((!st.name || st.name === "Station IRVE") && cp.name) st.name = cp.name;
    if (!st.operator && cp.operator) st.operator = cp.operator;
    if (!st.brand && cp.brand) st.brand = cp.brand;
    if (!st.address && cp.address) st.address = cp.address;
  }

  return [...byKey.values()].map((st) => ({
    id: st.id,
    stationId: st.stationId,
    name: st.name,
    operator: st.operator,
    brand: st.brand,
    address: st.address,
    lat: st.lat,
    lon: st.lon,
    powerKwMax: st.powerKwMax ?? null,
    powerTiers: [...st.powerTiers].sort(),
    connectors: [...st.connectors].sort(),
    chargePointCount: st.chargePointCount,
    pdcIds: [...st.pdcIds].sort(),
    isOnHighway: st.isOnHighway,
    source: source,
    provenance: [...st.sources].sort().map((p) => ({ provider: p })),
    updatedAt: st.updatedAt,
  }));
}
