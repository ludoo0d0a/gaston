#!/usr/bin/env node
/**
 * Seed local D1 with Audun-le-Tiche fixture approaches + matching zone rows
 * so the radar map can be demoed without a full Geofabrik download.
 *
 * Usage: node scripts/ingest/seed-audun-demo.mjs [--local|--remote]
 */
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { extractApproachesFromOsmXml } from "./lib/osmExtractApproaches.mjs";
import { persistApproaches } from "./lib/writeApproaches.mjs";
import {
  ZONE_COLUMNS,
  zoneSqlCells,
  replaceSourceRows,
} from "./lib/d1.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const FIXTURE = join(__dirname, "fixtures/audun-le-tiche");
const local = !process.argv.includes("--remote");

const xml = readFileSync(join(FIXTURE, "roads.osm"), "utf8");
const meta = JSON.parse(readFileSync(join(FIXTURE, "radars.json"), "utf8"));

const radars = meta.radars.map((r) => ({
  id: r.id,
  lat: r.lat,
  lon: r.lon,
  bidirectional: r.bidirectional,
  vma: r.vma,
  type: r.type,
}));

const approaches = extractApproachesFromOsmXml(xml, radars, {
  datasetVersion: "fixture-audun-le-tiche",
});
console.log(JSON.stringify({ event: "approaches", rows: approaches.length }));

const written = persistApproaches(approaches, {
  provider: "osm",
  local,
  replace: true,
  uploadR2: false,
});
console.log(JSON.stringify({ event: "approaches_written", ...written }));

const now = new Date().toISOString();
const zones = radars.map((r) => ({
  id: r.id,
  source: "france-radars",
  kind: "speed_control",
  lat: r.lat,
  lon: r.lon,
  radius_m: null,
  vma: r.vma,
  updated_at: now,
  props: {
    type: r.type,
    aac_zone: true,
    bidirectional: r.bidirectional === true,
    label: meta.radars.find((x) => x.id === r.id)?.label,
  },
}));

const zoneWrite = replaceSourceRows({
  table: "zones",
  source: "france-radars",
  columns: ZONE_COLUMNS,
  rows: zones.map((z) => zoneSqlCells(z)),
  local,
  mode: "upsert",
});
console.log(JSON.stringify({ event: "zones_written", ...zoneWrite }));
