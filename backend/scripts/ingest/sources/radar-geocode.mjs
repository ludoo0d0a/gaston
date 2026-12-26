/**
 * Fill missing reverse-geocoded addresses on radar zones (D1).
 * Also stamps props.category from type + VMA (road class left null here;
 * public API re-resolves with approach road_class when available).
 *
 * Env:
 *   GEOCODE_COUNTRY=FR|LU|all
 *   GEOCODE_FORCE=1  refresh even when address present
 */
import { geocodeZones } from "../lib/geocode.mjs";
import { radarCategory } from "../lib/radarCategory.mjs";
import { loadRadarZonesForGeocode } from "../lib/d1Query.mjs";
import { replaceSourceRows, zoneSqlCells, ZONE_COLUMNS } from "../lib/d1.mjs";

export const id = "radar-geocode";

export async function ingest(options = {}) {
  const local = options.local !== false && process.env.D1_LOCAL === "1"
    ? true
    : options.local === true;
  // actual local/remote decided in writeResult / run.mjs via CLI flags —
  // ingest() only loads; write happens in writeResult after run.mjs sets context.
  // For this source we do load+geocode+write in writeResult because we need --remote.
  return {
    table: "radar_geocode",
    source: id,
    country: options.country || process.env.GEOCODE_COUNTRY || "all",
    force:
      options.force === true ||
      process.env.GEOCODE_FORCE === "1" ||
      process.env.GEOCODE_FORCE === "true",
  };
}

export async function writeResult(result, { local, replace }) {
  const country = result.country || "all";
  const force = Boolean(result.force);
  const zones = loadRadarZonesForGeocode({ local, country });
  console.log(
    JSON.stringify({
      event: "geocode_start",
      country,
      force,
      candidates: zones.length,
      local,
    }),
  );

  const { zones: enriched, filled, skipped, failed, filledIds } =
    await geocodeZones(zones, {
      force,
      onProgress: ({ filled: f, skipped: s, failed: fail, id: zid }) => {
        if ((f + s + fail) % 100 === 0) {
          console.log(
            JSON.stringify({
              event: "geocode_progress",
              filled: f,
              skipped: s,
              failed: fail,
              last: zid,
            }),
          );
        }
      },
    });

  const now = new Date().toISOString();
  // Group by source for upsert (replaceSourceRows is per-source).
  const bySource = new Map();
  for (const z of enriched) {
    if (!force && !filledIds.has(z.id)) continue;
    const props = { ...(z.props || {}) };
    const cat = radarCategory({
      type: props.type || props.type_de_radar,
      vma: z.vma,
      country: props.country,
      source: z.source,
    });
    props.category = {
      id: cat.id,
      label: cat.label,
      color: cat.color,
      icon: cat.icon,
      resolved_at: now,
    };
    const row = { ...z, props, updated_at: now };
    if (!bySource.has(z.source)) bySource.set(z.source, []);
    bySource.get(z.source).push(row);
  }

  let written = 0;
  for (const [source, rows] of bySource) {
    const toWrite = rows;
    if (toWrite.length === 0) continue;
    const sqlRows = toWrite.map((r) => zoneSqlCells(r));
    const w = replaceSourceRows({
      table: "zones",
      source,
      columns: ZONE_COLUMNS,
      rows: sqlRows,
      local,
      mode: "upsert",
      batchSize: 25,
    });
    written += w.written;
  }

  console.log(
    JSON.stringify({
      event: "geocode_done",
      filled,
      skipped,
      failed,
      written,
    }),
  );
  return { filled, skipped, failed, written };
}
