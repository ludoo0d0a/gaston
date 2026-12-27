#!/usr/bin/env node
/**
 * Build (+ optional R2 upload) radar tiles from dumps / fixtures / D1.
 *
 *   node scripts/tiles/run.mjs --fixture
 *   node scripts/tiles/run.mjs --from-dumps [--upload] [--dry-run]
 *   node scripts/tiles/run.mjs --from-d1 [--upload]   # after Free D1 reset; quota preflight
 */
import { readFileSync, existsSync, readdirSync, mkdirSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { spawnSync } from "node:child_process";
import { buildRadarTiles, readManifest } from "./buildTiles.mjs";
import { planAndUploadTiles, writeUploadPlan } from "./uploadTiles.mjs";
import {
  loadRadarZonesForTiles,
  loadRadarApproachesForTiles,
  loadRadarOverrides,
} from "../ingest/lib/d1Query.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const BACKEND_ROOT = join(__dirname, "../..");
const DUMP_ROOT = join(BACKEND_ROOT, ".cache/dumps");
const OUT_ROOT = join(BACKEND_ROOT, ".cache/radar-tiles");

function argFlag(name) {
  return process.argv.includes(`--${name}`);
}

function loadNdjson(path) {
  if (!existsSync(path)) return [];
  return readFileSync(path, "utf8")
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean)
    .map((l) => {
      try {
        return JSON.parse(l);
      } catch {
        return null;
      }
    })
    .filter(Boolean);
}

function loadFixture() {
  const dir = join(__dirname, "fixtures/sample");
  const radars = JSON.parse(readFileSync(join(dir, "radars.json"), "utf8"));
  const approaches = loadNdjson(join(dir, "approaches.ndjson"));
  const overrides = existsSync(join(dir, "overrides.json"))
    ? JSON.parse(readFileSync(join(dir, "overrides.json"), "utf8"))
    : [];
  return { radars, approaches, overrides };
}

function loadFromDumps() {
  const radars = [];
  const approaches = [];
  // Prefer approach dumps; zones may live as NDJSON under france-radars / luxembourg-radars.
  for (const name of ["france-radars", "luxembourg-radars"]) {
    const dir = join(DUMP_ROOT, name);
    if (!existsSync(dir)) continue;
    for (const f of readdirSync(dir)) {
      if (f.endsWith(".ndjson") && f.includes("zone")) {
        radars.push(...loadNdjson(join(dir, f)));
      }
    }
  }
  for (const name of ["radar-approaches-osm", "radar-approaches-overture"]) {
    const dir = join(DUMP_ROOT, name);
    if (!existsSync(dir)) continue;
    for (const f of readdirSync(dir)) {
      if (f.endsWith(".ndjson")) {
        approaches.push(...loadNdjson(join(dir, f)));
      }
    }
  }
  // Audun fixture fallback for local smoke when dumps empty.
  if (radars.length === 0) {
    const audun = join(
      BACKEND_ROOT,
      "scripts/ingest/fixtures/audun-le-tiche/radars.json",
    );
    if (existsSync(audun)) {
      const meta = JSON.parse(readFileSync(audun, "utf8"));
      for (const r of meta.radars || []) {
        radars.push({
          id: r.id,
          lat: r.lat,
          lon: r.lon,
          vma: r.vma,
          type: r.type,
          bidirectional: r.bidirectional,
          country: "FR",
          source: "france-radars",
          props: { type: r.type, label: r.label },
        });
      }
    }
  }
  return { radars, approaches, overrides: [] };
}

function runQuotaPreflight({ minReads = 200_000, minWrites = 2_000 } = {}) {
  const check = join(__dirname, "../ingest/lib/d1QuotaCheck.mjs");
  const result = spawnSync(
    process.execPath,
    [
      check,
      `--min-reads-remaining=${minReads}`,
      `--min-writes-remaining=${minWrites}`,
      "--allow-missing",
    ],
    { cwd: BACKEND_ROOT, encoding: "utf8", env: process.env },
  );
  if (result.stdout) process.stdout.write(result.stdout);
  if (result.stderr) process.stderr.write(result.stderr);
  return result.status ?? 1;
}

function loadFromD1({ local = false } = {}) {
  const radars = loadRadarZonesForTiles({ local });
  const approaches = loadRadarApproachesForTiles({ local });
  const overrides = loadRadarOverrides({ local });
  return { radars, approaches, overrides };
}

/** Hash-diff against the live R2 manifest so GHA republish skips unchanged cells. */
function fetchRemoteManifest() {
  const dest = join(OUT_ROOT, "previous-manifest.json");
  const result = spawnSync(
    "npx",
    [
      "wrangler",
      "r2",
      "object",
      "get",
      "gaston-dumps/radar-tiles/v2/manifest.json",
      "--file",
      dest,
      "--remote",
    ],
    { cwd: BACKEND_ROOT, encoding: "utf8", env: process.env },
  );
  if (result.status !== 0) {
    console.warn(
      JSON.stringify({
        event: "tiles_prev_manifest_missing",
        error: String(result.stderr || result.stdout || "r2 get failed").slice(0, 400),
      }),
    );
    return null;
  }
  return readManifest(dest);
}

async function main() {
  const useFixture = argFlag("fixture");
  const fromD1 = argFlag("from-d1");
  const fromDumps = argFlag("from-dumps") || (!useFixture && !fromD1);
  const upload = argFlag("upload");
  const dryRun = argFlag("dry-run") || !upload;
  const localD1 = argFlag("local");

  let input;
  if (useFixture) {
    input = loadFixture();
  } else if (fromD1) {
    const rc = runQuotaPreflight({ minReads: 200_000, minWrites: 2_000 });
    if (rc === 2) {
      console.error(
        JSON.stringify({
          event: "tiles_from_d1_skipped_quota",
          message: "D1 Free quota too low — skip tile build until 00:00 UTC",
        }),
      );
      process.exit(2);
    }
    if (rc !== 0) process.exit(rc);
    input = loadFromD1({ local: localD1 });
  } else {
    input = loadFromDumps();
  }

  if (!input.radars.length) {
    console.error(
      JSON.stringify({
        event: "tiles_no_radars",
        hint: fromD1
          ? "D1 has no radar zones — run Radars seed France / Luxembourg first"
          : "Pass --fixture, --from-d1, or place dumps under backend/.cache/dumps/",
      }),
    );
    process.exit(1);
  }

  mkdirSync(OUT_ROOT, { recursive: true });
  const prev =
    readManifest(join(OUT_ROOT, "manifest.json")) ||
    (upload && !dryRun ? fetchRemoteManifest() : null);
  const built = buildRadarTiles({
    ...input,
    outDir: OUT_ROOT,
    previousManifest: prev,
    status: "ok",
    githubRunUrl: process.env.GITHUB_RUN_URL || null,
  });

  const { plan } = planAndUploadTiles({
    outDir: OUT_ROOT,
    manifest: built.manifest,
    previousManifest: prev,
    upload,
    dryRun,
  });
  writeUploadPlan(OUT_ROOT, plan);

  console.log(
    JSON.stringify({
      event: "tiles_built",
      version: built.version,
      tiles: built.tileCount,
      radars: built.manifest.counts.radars,
      approaches: built.manifest.counts.approaches,
      regions: built.manifest.regions?.filter((r) => r.radars > 0).length,
      countries: built.manifest.countries,
      upload_plan: plan,
    }),
  );
}

main().catch((err) => {
  console.error(JSON.stringify({ event: "tiles_failed", error: String(err?.message || err) }));
  process.exit(1);
});
