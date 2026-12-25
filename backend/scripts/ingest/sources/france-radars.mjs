import { fetchJson, fetchText } from "../lib/fetch.mjs";
import { saveRawDump } from "../lib/cache.mjs";
import { dedupeRadars } from "../lib/dedupe.mjs";

const DATASET_API =
  "https://www.data.gouv.fr/api/1/datasets/liste-des-radars-fixes-en-france/";
const FALLBACK_CSV =
  "https://static.data.gouv.fr/resources/liste-des-radars-fixes-en-france/20251230-134204/jeu-de-donnees-liste-des-radars-fixes-en-france-12-2025.csv";

export const id = "france-radars";

/** Stable prop key from a data.gouv CSV header. */
export function csvKey(header) {
  return String(header || "")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "_")
    .replace(/^_|_$/g, "");
}

async function resolveCsvUrl() {
  try {
    const root = await fetchJson(DATASET_API, { label: "france-radars-dataset" });
    const resources = Array.isArray(root.resources) ? root.resources : [];
    const csvs = resources.filter((r) => {
      const format = String(r.format || "").toLowerCase();
      const mime = String(r.mime || "").toLowerCase();
      return format === "csv" || mime.includes("csv");
    });
    csvs.sort((a, b) =>
      String(b.last_modified || b.created_at || "").localeCompare(
        String(a.last_modified || a.created_at || ""),
      ),
    );
    if (csvs[0]?.url) return csvs[0].url;
  } catch {
    /* fallback */
  }
  return FALLBACK_CSV;
}

export async function ingest() {
  const url = await resolveCsvUrl();
  const csvText = await fetchText(url, { label: "france-radars-csv" });
  saveRawDump(id, "radars.csv", csvText);

  const lines = csvText
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);
  if (lines.length === 0) return { table: "zones", source: id, rows: [] };

  const header = lines[0].split(";").map((h) => h.trim());
  const keys = header.map(csvKey);
  let idIdx = keys.findIndex((k) => k === "numero" || k === "numero_de_radar" || k === "id");
  let typeIdx = keys.findIndex((k) => k.includes("type"));
  let vmaIdx = keys.findIndex((k) => k.includes("vma") || k.includes("vitesse"));
  let latIdx = keys.findIndex((k) => k.includes("lat"));
  let lonIdx = keys.findIndex((k) => k.includes("long") || k === "lon");
  if (idIdx < 0) idIdx = 0;
  if (typeIdx < 0) typeIdx = 1;
  if (vmaIdx < 0) vmaIdx = 3;
  if (latIdx < 0) latIdx = 4;
  if (lonIdx < 0) lonIdx = 5;

  const now = new Date().toISOString();
  const zones = [];
  for (let i = 1; i < lines.length; i++) {
    const parts = lines[i].split(";").map((p) => p.trim());
    if (parts.length <= Math.max(latIdx, lonIdx)) continue;
    const rid = parts[idIdx];
    if (!rid) continue;
    const lat = Number(String(parts[latIdx] || "").replace("+", "").replace(",", "."));
    const lon = Number(String(parts[lonIdx] || "").replace("+", "").replace(",", "."));
    if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
    const vmaRaw = parts[vmaIdx] || "NA";
    const vma = Number.parseInt(vmaRaw, 10);
    zones.push({
      id: `fr_radar_${rid}`,
      source: id,
      kind: "speed_control",
      lat,
      lon,
      radius_m: null,
      vma: Number.isFinite(vma) ? vma : null,
      updated_at: now,
      props: {
        country: "FR",
        // Every CSV column except coordinates (those are lat/lon columns).
        ...Object.fromEntries(
          keys.map((key, idx) => [key, parts[idx] ?? ""]).filter(([key]) => {
            return key && !key.includes("lat") && key !== "longitude" && !key.startsWith("long");
          }),
        ),
        type: parts[typeIdx] || "FIXE",
        aac_zone: true,
        provenance: [
          {
            provider: "data.gouv",
            source: id,
            external_id: String(rid),
            dataset_version: url,
            imported_at: now,
          },
        ],
      },
    });
  }

  return { table: "zones", source: id, rows: dedupeRadars(zones) };
}
