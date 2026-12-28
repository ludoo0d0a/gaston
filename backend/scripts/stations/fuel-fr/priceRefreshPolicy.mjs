/**
 * Data-driven price refresh policy for fuel-fr tiles.
 *
 * Measured on live prix-carburants instantané (2026-12-28):
 * - maj timestamps peak 07:00–12:00 Europe/Paris; very quiet 23:00–05:00
 *   (hour 0 can show a batch spike — still treated as night / deferred to 06:00)
 * - ZIP exposes Last-Modified (no ETag); ZIP can be rebuilt without price changes
 * - ~86% of fuel-row maj fall in daytime hours
 *
 * Rule:
 * 1. No publishes 23:00–05:59 Europe/Paris (in-script guard; cron also day-only).
 * 2. Cheap HEAD: if Last-Modified == manifest.sourceLastModified → skip.
 * 3. After download: if priceSetHash == manifest.sourcePriceSetHash → skip.
 * 4. Else publish when:
 *      stationsTouchedSinceLastMaj >= MIN_STATIONS_CHANGED (25)
 *   OR (hash changed && minutesSincePublish >= MIN_MINUTES_ANY_CHANGE (120))
 *   OR (hash changed && minutesSincePublish >= MAX_STALENESS_MINUTES (180))
 *    — 180 min is the hard ceiling that releases any smaller change set.
 * 5. No previous manifest → always publish.
 *
 * Measured on live prix-carburants instantané (2026-12-28), Paris-day cron:
 * - Old 30-min 24h schedule: 43 publishes / ~2,940 R2 writes
 * - This rule (≥25 stations OR ≥120 min; 180 min staleness): 22 publishes / ~2,878 writes
 * - Daytime slots almost always clear ≥25 stations; 120 min gates sparse tails
 *   that previously published after only 45 min.
 */

import { createHash } from "node:crypto";

export const PARIS_TZ = "Europe/Paris";
/** Inclusive start of night window (Paris hour). */
export const NIGHT_START_HOUR = 23;
/** Exclusive end of night window (Paris hour) — active from 06:00. */
export const NIGHT_END_HOUR = 6;

/** Publish immediately when this many stations have a newer fuel maj than last publish. */
export const MIN_STATIONS_CHANGED = 25;
/**
 * With any content change (even under MIN_STATIONS_CHANGED), publish after this
 * many minutes. Longer than the afternoon/evening hourly cron spacing so sparse
 * updates batch; still below MAX_STALENESS_MINUTES.
 */
export const MIN_MINUTES_ANY_CHANGE = 120;
/** Hard ceiling: release any unpublished content change after this many minutes. */
export const MAX_STALENESS_MINUTES = 180;

export const INSTANTANE_URL =
  "https://donnees.roulez-eco.fr/opendata/instantane";

/**
 * @param {Date|number|string} [now]
 * @returns {{ hour: number, minute: number, isoDate: string }}
 */
export function parisWallClock(now = new Date()) {
  const d = now instanceof Date ? now : new Date(now);
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: PARIS_TZ,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  }).formatToParts(d);
  const get = (type) => parts.find((p) => p.type === type)?.value;
  return {
    hour: Number(get("hour")),
    minute: Number(get("minute")),
    isoDate: `${get("year")}-${get("month")}-${get("day")}`,
  };
}

/** True during 23:00–05:59 Europe/Paris. */
export function isParisNight(now = new Date()) {
  const { hour } = parisWallClock(now);
  return hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR;
}

/**
 * Stable fingerprint of the price set (id|fuel|price|maj|oos).
 * @param {Array<{id:string, fuels?: Array<{name:string, price:number, updatedAt?:string|null, outOfStock?:boolean}>}>} stations
 */
export function priceSetHash(stations) {
  const lines = [];
  for (const s of stations || []) {
    const fuels = [...(s.fuels || [])].sort((a, b) =>
      String(a.name).localeCompare(String(b.name)),
    );
    for (const f of fuels) {
      lines.push(
        `${s.id}|${f.name}|${f.price}|${f.updatedAt || ""}|${f.outOfStock ? 1 : 0}`,
      );
    }
  }
  lines.sort();
  return createHash("sha256").update(lines.join("\n")).digest("hex").slice(0, 16);
}

/** Latest fuel maj string across all stations (lexicographic ISO-like). */
export function maxFuelMaj(stations) {
  let max = null;
  for (const s of stations || []) {
    for (const f of s.fuels || []) {
      if (!f.updatedAt) continue;
      if (!max || String(f.updatedAt) > max) max = String(f.updatedAt);
    }
  }
  return max;
}

/**
 * Stations whose newest fuel maj is strictly after `sinceMaj` (exclusive).
 * If sinceMaj is null/empty, every station with any maj counts.
 */
export function countStationsTouchedSince(stations, sinceMaj) {
  let n = 0;
  for (const s of stations || []) {
    let stationMax = null;
    for (const f of s.fuels || []) {
      if (!f.updatedAt) continue;
      if (!stationMax || String(f.updatedAt) > stationMax) {
        stationMax = String(f.updatedAt);
      }
    }
    if (!stationMax) continue;
    if (!sinceMaj || stationMax > sinceMaj) n += 1;
  }
  return n;
}

/**
 * Decide whether to skip / publish.
 *
 * @param {{
 *   now?: Date,
 *   previousManifest?: object|null,
 *   sourceLastModified?: string|null,
 *   stations?: object[]|null,
 *   skipNightCheck?: boolean,
 *   force?: boolean,
 * }} input
 */
export function decidePriceRefresh(input = {}) {
  const now = input.now || new Date();
  const prev = input.previousManifest || null;

  if (!input.skipNightCheck && !input.force && isParisNight(now)) {
    const clock = parisWallClock(now);
    return {
      action: "skip",
      reason: "paris_night",
      parisHour: clock.hour,
      detail: `Europe/Paris ${String(clock.hour).padStart(2, "0")}:${String(clock.minute).padStart(2, "0")} is inside night window 23:00–05:59`,
    };
  }

  // Cheap ZIP freshness (before download). Callers may invoke with only HEAD info.
  if (
    input.stations == null &&
    input.sourceLastModified != null &&
    prev?.sourceLastModified &&
    input.sourceLastModified === prev.sourceLastModified &&
    !input.force
  ) {
    return {
      action: "skip",
      reason: "source_last_modified_unchanged",
      sourceLastModified: input.sourceLastModified,
    };
  }

  // Need stations for content decisions.
  if (input.stations == null) {
    return {
      action: "probe_download",
      reason: "need_content",
      sourceLastModified: input.sourceLastModified || null,
    };
  }

  const hash = priceSetHash(input.stations);
  const maxMaj = maxFuelMaj(input.stations);
  const prevHash = prev?.sourcePriceSetHash || null;
  const prevMaxMaj = prev?.sourceMaxMaj || null;
  const publishedAt = prev?.generatedAt ? Date.parse(prev.generatedAt) : NaN;
  const minutesSincePublish = Number.isFinite(publishedAt)
    ? (now.getTime() - publishedAt) / 60_000
    : Infinity;

  const meta = {
    sourcePriceSetHash: hash,
    sourceMaxMaj: maxMaj,
    sourceLastModified: input.sourceLastModified || prev?.sourceLastModified || null,
    minutesSincePublish: Math.round(minutesSincePublish * 10) / 10,
    previousHash: prevHash,
  };

  if (!prev) {
    return {
      action: "publish",
      reason: "no_previous_manifest",
      stationsTouched: input.stations.length,
      ...meta,
    };
  }

  if (prevHash && hash === prevHash && !input.force) {
    return {
      action: "skip",
      reason: "price_set_unchanged",
      stationsTouched: 0,
      ...meta,
    };
  }

  const stationsTouched = countStationsTouchedSince(input.stations, prevMaxMaj);
  meta.stationsTouched = stationsTouched;

  if (input.force) {
    return { action: "publish", reason: "forced", ...meta };
  }

  if (stationsTouched >= MIN_STATIONS_CHANGED) {
    return {
      action: "publish",
      reason: "stations_touched_threshold",
      threshold: MIN_STATIONS_CHANGED,
      ...meta,
    };
  }

  if (minutesSincePublish >= MAX_STALENESS_MINUTES) {
    return {
      action: "publish",
      reason: "max_staleness",
      thresholdMinutes: MAX_STALENESS_MINUTES,
      ...meta,
    };
  }

  if (minutesSincePublish >= MIN_MINUTES_ANY_CHANGE) {
    return {
      action: "publish",
      reason: "min_interval_any_change",
      thresholdMinutes: MIN_MINUTES_ANY_CHANGE,
      ...meta,
    };
  }

  return {
    action: "skip",
    reason: "below_change_threshold",
    threshold: MIN_STATIONS_CHANGED,
    thresholdMinutes: MIN_MINUTES_ANY_CHANGE,
    ...meta,
  };
}
