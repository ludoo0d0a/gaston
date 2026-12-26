#!/usr/bin/env node
/**
 * Preflight: abort remote D1-heavy ingest when Free daily row quota is nearly exhausted.
 *
 * Uses Cloudflare GraphQL Analytics (same fields as Worker /v1/admin/d1-quota).
 * Env: CLOUDFLARE_API_TOKEN (or CF_ANALYTICS_TOKEN), CLOUDFLARE_ACCOUNT_ID
 *
 * Exit codes:
 *   0 — OK to proceed (or skipped locally / missing token with --allow-missing)
 *   2 — blocked / would exceed remaining budget
 *   1 — fetch/config error
 *
 * Flags:
 *   --min-reads-remaining=N   default 400000 (~one light region matrix headroom)
 *   --min-writes-remaining=N  default 5000
 *   --allow-missing           warn and exit 0 if token/account absent
 */
const READ_LIMIT = 5_000_000;
const WRITE_LIMIT = 100_000;

function argValue(name, fallback) {
  const prefix = `--${name}=`;
  const hit = process.argv.find((a) => a.startsWith(prefix));
  if (!hit) return fallback;
  const n = Number(hit.slice(prefix.length));
  return Number.isFinite(n) ? n : fallback;
}

const minReads = argValue("min-reads-remaining", 400_000);
const minWrites = argValue("min-writes-remaining", 5_000);
const allowMissing = process.argv.includes("--allow-missing");

const token = (
  process.env.CF_ANALYTICS_TOKEN ||
  process.env.CLOUDFLARE_API_TOKEN ||
  process.env.CLOUDFLARE_RADAR_API_TOKEN ||
  ""
).trim();
const accountId = (process.env.CLOUDFLARE_ACCOUNT_ID || "").trim();

function utcDate(d = new Date()) {
  return d.toISOString().slice(0, 10);
}

function nextUtcMidnight(now = new Date()) {
  return new Date(
    Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1),
  );
}

function formatParis(d) {
  return new Intl.DateTimeFormat("fr-FR", {
    timeZone: "Europe/Paris",
    dateStyle: "short",
    timeStyle: "short",
  }).format(d);
}

const QUERY = `
query D1QuotaToday($accountTag: string!, $day: Date!) {
  viewer {
    accounts(filter: { accountTag: $accountTag }) {
      daily: d1AnalyticsAdaptiveGroups(
        limit: 10
        filter: { date_geq: $day, date_leq: $day }
        orderBy: [date_DESC]
      ) {
        sum { rowsRead rowsWritten }
        dimensions { date }
      }
    }
  }
}
`;

async function main() {
  if (!token || !accountId) {
    const msg =
      "D1 quota preflight skipped — CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID missing (need Account Analytics: Read).";
    if (allowMissing) {
      console.warn(`::warning::${msg}`);
      process.exit(0);
    }
    console.error(`::error::${msg}`);
    process.exit(1);
  }

  const day = utcDate();
  const res = await fetch("https://api.cloudflare.com/client/v4/graphql", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify({
      query: QUERY,
      variables: { accountTag: accountId, day },
    }),
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok || body.errors?.length) {
    const err = body.errors?.[0]?.message || `HTTP ${res.status}`;
    console.error(`::error::D1 quota GraphQL failed: ${err}`);
    console.error(
      "Ensure CLOUDFLARE_RADAR_API_TOKEN has Account Analytics: Read.",
    );
    process.exit(1);
  }

  const row = body.data?.viewer?.accounts?.[0]?.daily?.[0];
  const reads = Number(row?.sum?.rowsRead ?? 0);
  const writes = Number(row?.sum?.rowsWritten ?? 0);
  const readsLeft = Math.max(0, READ_LIMIT - reads);
  const writesLeft = Math.max(0, WRITE_LIMIT - writes);
  const reset = nextUtcMidnight();
  const resetParis = formatParis(reset);

  console.log(
    `D1 Free today ${day}: reads ${reads.toLocaleString("en-US")}/${READ_LIMIT.toLocaleString("en-US")} (${readsLeft.toLocaleString("en-US")} left), writes ${writes.toLocaleString("en-US")}/${WRITE_LIMIT.toLocaleString("en-US")} (${writesLeft.toLocaleString("en-US")} left)`,
  );
  console.log(`Reset 00:00 UTC = ${resetParis} Europe/Paris`);

  const blockedReads = readsLeft < minReads || reads >= READ_LIMIT;
  const blockedWrites = writesLeft < minWrites || writes >= WRITE_LIMIT;
  if (blockedReads || blockedWrites) {
    console.error(
      `::error::D1 Free quota too low for ingest (need ≥${minReads} reads and ≥${minWrites} writes remaining). Abort until reset ${resetParis} (Paris).`,
    );
    process.exit(2);
  }
  console.log("✓ D1 quota headroom OK — proceeding");
  process.exit(0);
}

main().catch((err) => {
  console.error(`::error::${err?.message || err}`);
  process.exit(1);
});
