#!/usr/bin/env node
/**
 * D1 read/write audit — GraphQL daily totals + wrangler d1 insights (top queries).
 *
 * Env: CLOUDFLARE_API_TOKEN | CLOUDFLARE_RADAR_API_TOKEN, CLOUDFLARE_ACCOUNT_ID
 *
 * Usage:
 *   node scripts/ingest/lib/d1InsightsAudit.mjs
 *   node scripts/ingest/lib/d1InsightsAudit.mjs --time-period=1d --limit=25
 */
import { spawnSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../../..");
const READ_LIMIT = 5_000_000;
const WRITE_LIMIT = 100_000;

function argValue(name, fallback) {
  const prefix = `--${name}=`;
  const hit = process.argv.find((a) => a.startsWith(prefix));
  return hit ? hit.slice(prefix.length) : fallback;
}

const token = (
  process.env.CF_ANALYTICS_TOKEN ||
  process.env.CLOUDFLARE_API_TOKEN ||
  process.env.CLOUDFLARE_RADAR_API_TOKEN ||
  ""
).trim();
const accountId = (process.env.CLOUDFLARE_ACCOUNT_ID || "").trim();
const timePeriod = argValue("time-period", "1d");
const limit = Number(argValue("limit", "25")) || 25;

const GRAPHQL = `
query D1QuotaRange($accountTag: string!, $from: Date!, $to: Date!) {
  viewer {
    accounts(filter: { accountTag: $accountTag }) {
      daily: d1AnalyticsAdaptiveGroups(
        limit: 14
        filter: { date_geq: $from, date_leq: $to }
        orderBy: [date_DESC]
      ) {
        sum { rowsRead rowsWritten }
        dimensions { date }
      }
    }
  }
}
`;

function utcDate(d = new Date()) {
  return d.toISOString().slice(0, 10);
}

async function graphqlTotals() {
  const to = utcDate();
  const fromDate = new Date();
  fromDate.setUTCDate(fromDate.getUTCDate() - 3);
  const from = utcDate(fromDate);
  const res = await fetch("https://api.cloudflare.com/client/v4/graphql", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      query: GRAPHQL,
      variables: { accountTag: accountId, from, to },
    }),
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok || body.errors?.length) {
    throw new Error(
      body.errors?.[0]?.message || `GraphQL HTTP ${res.status}`,
    );
  }
  return body.data?.viewer?.accounts?.[0]?.daily || [];
}

function runInsights() {
  const args = [
    "wrangler",
    "d1",
    "insights",
    "gaston-pois",
    `--time-period=${timePeriod}`,
    "--sort-by=reads",
    "--sort-type=sum",
    "--sort-direction=DESC",
    `--limit=${limit}`,
    "--json",
  ];
  const result = spawnSync("npx", args, {
    cwd: BACKEND_ROOT,
    encoding: "utf8",
    env: {
      ...process.env,
      CLOUDFLARE_API_TOKEN: token,
      CLOUDFLARE_ACCOUNT_ID: accountId,
    },
    maxBuffer: 16 * 1024 * 1024,
  });
  if (result.status !== 0) {
    return {
      ok: false,
      stderr: (result.stderr || result.stdout || "").slice(0, 4000),
    };
  }
  try {
    return { ok: true, data: JSON.parse((result.stdout || "").trim() || "null") };
  } catch {
    return { ok: true, raw: result.stdout };
  }
}

async function main() {
  if (!token || !accountId) {
    console.error(
      "::error::Need CLOUDFLARE_RADAR_API_TOKEN (or CLOUDFLARE_API_TOKEN) and CLOUDFLARE_ACCOUNT_ID",
    );
    process.exit(1);
  }

  console.log("## D1 GraphQL daily totals\n");
  const daily = await graphqlTotals();
  for (const row of daily) {
    const reads = Number(row?.sum?.rowsRead ?? 0);
    const writes = Number(row?.sum?.rowsWritten ?? 0);
    const day = row?.dimensions?.date || "?";
    console.log(
      `- ${day}: reads ${reads.toLocaleString("en-US")} / ${READ_LIMIT.toLocaleString("en-US")} (${Math.round((100 * reads) / READ_LIMIT)}%), writes ${writes.toLocaleString("en-US")} / ${WRITE_LIMIT.toLocaleString("en-US")}`,
    );
  }

  console.log("\n## wrangler d1 insights (sorted by rowsRead sum)\n");
  const insights = runInsights();
  if (!insights.ok) {
    console.log("Insights failed:");
    console.log(insights.stderr);
    process.exit(2);
  }
  console.log("```json");
  console.log(JSON.stringify(insights.data ?? insights.raw, null, 2));
  console.log("```");
}

main().catch((err) => {
  console.error(String(err?.stack || err));
  process.exit(1);
});
