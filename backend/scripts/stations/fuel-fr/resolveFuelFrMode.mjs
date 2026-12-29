#!/usr/bin/env node
/**
 * Resolve fuel-fr-tiles workflow mode from the GitHub Actions event.
 *
 * Scheduled runs: GitHub sets `github.event.schedule` to the exact cron string
 * that fired (docs: "Access the schedule event that triggered the workflow
 * through the github.event.schedule context"). Match that — do NOT infer from
 * wall-clock time (scheduled runs in this repo often start hours late).
 *
 * @see https://docs.github.com/en/actions/using-workflows/events-that-trigger-workflows#schedule
 *
 * Usage (CI):
 *   node resolveFuelFrMode.mjs --event schedule --schedule '20 3 * * 0'
 *   node resolveFuelFrMode.mjs --event workflow_dispatch --mode prices --upload true --force false
 *
 * Prints `mode=…`, `upload=…`, `force=…` lines (GITHUB_OUTPUT-friendly).
 */

/** Cron strings must match `.github/workflows/fuel-fr-tiles.yml` character-for-character. */
export const PRICE_CRONS = [
  "5,35 4-10 * * *",
  "20 11-16 * * *",
  "20 17-20 * * *",
];

/** Sunday brand catalog refresh. */
export const BRANDS_CRON = "20 3 * * 0";

export const ALL_SCHEDULE_CRONS = [...PRICE_CRONS, BRANDS_CRON];

/**
 * @param {{
 *   eventName: string,
 *   schedule?: string|null,
 *   dispatchMode?: string|null,
 *   dispatchUpload?: string|boolean|null,
 *   dispatchForce?: string|boolean|null,
 * }} input
 * @returns {{ mode: string, upload: boolean, force: boolean, reason: string }}
 */
export function resolveFuelFrMode(input) {
  const eventName = String(input.eventName || "");

  if (eventName === "schedule") {
    const schedule = String(input.schedule || "");
    if (schedule === BRANDS_CRON) {
      return {
        mode: "brands",
        upload: true,
        force: false,
        reason: "schedule_brands_cron",
      };
    }
    if (PRICE_CRONS.includes(schedule)) {
      return {
        mode: "prices",
        upload: true,
        force: false,
        reason: "schedule_prices_cron",
      };
    }
    throw new Error(
      `Unknown github.event.schedule cron ${JSON.stringify(schedule)}; expected one of ${ALL_SCHEDULE_CRONS.map((c) => JSON.stringify(c)).join(", ")}`,
    );
  }

  const mode = String(input.dispatchMode || "prices");
  const allowed = new Set(["prices", "brands", "both", "fixture"]);
  if (!allowed.has(mode)) {
    throw new Error(`Invalid workflow_dispatch mode: ${mode}`);
  }
  return {
    mode,
    upload: parseBool(input.dispatchUpload, true),
    force: parseBool(input.dispatchForce, false),
    reason: "workflow_dispatch",
  };
}

function parseBool(value, defaultValue) {
  if (value == null || value === "") return defaultValue;
  if (typeof value === "boolean") return value;
  const s = String(value).toLowerCase();
  if (s === "true" || s === "1" || s === "yes") return true;
  if (s === "false" || s === "0" || s === "no") return false;
  return defaultValue;
}

function parseArgs(argv) {
  const out = {
    eventName: "workflow_dispatch",
    schedule: null,
    dispatchMode: "prices",
    dispatchUpload: "true",
    dispatchForce: "false",
  };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    const next = argv[i + 1];
    if (a === "--event" && next) {
      out.eventName = next;
      i++;
    } else if (a === "--schedule" && next != null) {
      out.schedule = next;
      i++;
    } else if (a === "--mode" && next) {
      out.dispatchMode = next;
      i++;
    } else if (a === "--upload" && next != null) {
      out.dispatchUpload = next;
      i++;
    } else if (a === "--force" && next != null) {
      out.dispatchForce = next;
      i++;
    }
  }
  return out;
}

const isMain =
  Boolean(process.argv[1]) &&
  String(process.argv[1]).replace(/\\/g, "/").endsWith("resolveFuelFrMode.mjs");

if (isMain) {
  const resolved = resolveFuelFrMode(parseArgs(process.argv.slice(2)));
  // stdout only — CI appends to $GITHUB_OUTPUT (avoid double-write).
  console.log(`mode=${resolved.mode}`);
  console.log(`upload=${resolved.upload}`);
  console.log(`force=${resolved.force}`);
}
