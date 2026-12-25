/**
 * Reverse geocoding for radar zones (ingest-time only).
 * FR → Géoplateforme / BAN (data.geopf.fr), ~50 req/s.
 * LU → Nominatim OSM (1 req/s, requires identifying User-Agent).
 */
import { setTimeout as sleep } from "node:timers/promises";

const GEOPF_REVERSE = "https://data.geopf.fr/geocodage/reverse";
const NOMINATIM_REVERSE = "https://nominatim.openstreetmap.org/reverse";
const UA =
  "GastonRadarIngest/1.0 (https://github.com/ludoo0d0a/gaston; ludovic.valente@gmail.com)";

/**
 * @typedef {{
 *   street: string|null,
 *   housenumber: string|null,
 *   postcode: string|null,
 *   city: string|null,
 *   department: string|null,
 *   label: string|null,
 *   geocoded_at: string,
 *   provider: string,
 *   provenance: object,
 * }} RadarAddress
 */

export function hasAddress(props) {
  const a = props?.address;
  return Boolean(a && (a.geocoded_at || a.label || a.city || a.street));
}

/** Parse BAN `context` like "57, Moselle, Grand Est". */
export function parseBanContext(context) {
  if (!context) return { department: null, departmentCode: null };
  const parts = String(context)
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  if (parts.length >= 2) {
    return { departmentCode: parts[0], department: parts[1] };
  }
  return { department: parts[0] || null, departmentCode: null };
}

export function normalizeBanFeature(feature, { lat, lon, now }) {
  const p = feature?.properties || {};
  const { department, departmentCode } = parseBanContext(p.context);
  return {
    street: p.street || p.name || null,
    housenumber: p.housenumber || null,
    postcode: p.postcode || null,
    city: p.city || p.municipality || null,
    department: department,
    department_code: departmentCode,
    label: p.label || null,
    geocoded_at: now,
    provider: "geopf-ban",
    provenance: {
      provider: "geopf-ban",
      source: "data.geopf.fr/geocodage/reverse",
      external_id: p.id || p.banId || null,
      score: p.score ?? null,
      distance_m: p.distance ?? null,
      query: { lat, lon },
      imported_at: now,
      license: "ODbL / BAN — Etalab",
    },
  };
}

export function normalizeNominatim(json, { lat, lon, now }) {
  const a = json?.address || {};
  const street =
    a.road || a.pedestrian || a.residential || a.footway || a.path || null;
  const city =
    a.city || a.town || a.village || a.municipality || a.suburb || null;
  const canton = a.county || a.state_district || a.state || null;
  const label = json?.display_name || null;
  return {
    street,
    housenumber: a.house_number || null,
    postcode: a.postcode || null,
    city,
    department: canton,
    department_code: a["ISO3166-2-lvl6"] || null,
    label,
    geocoded_at: now,
    provider: "nominatim",
    provenance: {
      provider: "nominatim",
      source: "nominatim.openstreetmap.org",
      external_id: json?.osm_id != null ? `${json.osm_type}/${json.osm_id}` : null,
      query: { lat, lon },
      imported_at: now,
      license: "ODbL — © OpenStreetMap contributors",
      attribution: "© OpenStreetMap contributors",
    },
  };
}

export async function reverseGeocodeBan(lat, lon, { fetchImpl = fetch } = {}) {
  const url = new URL(GEOPF_REVERSE);
  url.searchParams.set("lon", String(lon));
  url.searchParams.set("lat", String(lat));
  url.searchParams.set("limit", "1");
  const res = await fetchImpl(url, {
    headers: { Accept: "application/json", "User-Agent": UA },
  });
  if (!res.ok) {
    throw new Error(`geopf reverse HTTP ${res.status}`);
  }
  const data = await res.json();
  const feature = data?.features?.[0];
  if (!feature) return null;
  return normalizeBanFeature(feature, {
    lat,
    lon,
    now: new Date().toISOString(),
  });
}

export async function reverseGeocodeNominatim(
  lat,
  lon,
  { fetchImpl = fetch } = {},
) {
  const url = new URL(NOMINATIM_REVERSE);
  url.searchParams.set("lat", String(lat));
  url.searchParams.set("lon", String(lon));
  url.searchParams.set("format", "json");
  url.searchParams.set("addressdetails", "1");
  const res = await fetchImpl(url, {
    headers: { Accept: "application/json", "User-Agent": UA },
  });
  if (!res.ok) {
    throw new Error(`nominatim reverse HTTP ${res.status}`);
  }
  const data = await res.json();
  if (!data || data.error) return null;
  return normalizeNominatim(data, {
    lat,
    lon,
    now: new Date().toISOString(),
  });
}

/**
 * Pick provider from country / zone id.
 * @returns {"geopf-ban"|"nominatim"}
 */
export function geocodeProviderFor(zone) {
  const country = String(zone?.props?.country || "").toUpperCase();
  const id = String(zone?.id || "");
  if (country === "LU" || id.startsWith("lu_") || id.startsWith("osm_node_")) {
    return "nominatim";
  }
  return "geopf-ban";
}

/**
 * FR prefers BAN; when BAN has no nearby address (common on rural/autoroute
 * mid-spans), fall back to Nominatim so street/commune still get filled.
 */
export async function reverseGeocodeZone(zone, { fetchImpl = fetch } = {}) {
  const provider = geocodeProviderFor(zone);
  if (provider === "nominatim") {
    return reverseGeocodeNominatim(zone.lat, zone.lon, { fetchImpl });
  }
  const ban = await reverseGeocodeBan(zone.lat, zone.lon, { fetchImpl });
  if (ban) return ban;
  return reverseGeocodeNominatim(zone.lat, zone.lon, { fetchImpl });
}

/** Sequential geocode with polite pacing. */
export async function geocodeZones(zones, {
  fetchImpl = fetch,
  force = false,
  onProgress = null,
} = {}) {
  const out = [];
  const filledIds = new Set();
  let filled = 0;
  let skipped = 0;
  let failed = 0;
  for (const zone of zones) {
    const props = { ...(zone.props || {}) };
    if (!force && hasAddress(props)) {
      skipped += 1;
      out.push(zone);
      continue;
    }
    const preferred = geocodeProviderFor(zone);
    try {
      const address = await reverseGeocodeZone(zone, { fetchImpl });
      if (address) {
        props.address = address;
        filled += 1;
        filledIds.add(zone.id);
      } else {
        failed += 1;
      }
      // Nominatim policy: 1 req/s (LU primary, or FR BAN miss fallback).
      const usedNominatim =
        preferred === "nominatim" || address?.provider === "nominatim" || !address;
      await sleep(usedNominatim ? 1100 : 25);
    } catch (err) {
      failed += 1;
      console.warn(
        JSON.stringify({
          event: "geocode_fail",
          id: zone.id,
          error: String(err?.message || err),
        }),
      );
      await sleep(preferred === "nominatim" ? 1100 : 25);
    }
    out.push({ ...zone, props });
    if (onProgress) onProgress({ filled, skipped, failed, id: zone.id });
  }
  return { zones: out, filled, skipped, failed, filledIds };
}
