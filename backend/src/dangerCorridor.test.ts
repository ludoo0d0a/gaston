import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, it } from "node:test";
import { bufferApproachPath, corridorsForApproaches } from "./dangerCorridor.ts";
import { extractApproachesFromOsmXml } from "../scripts/ingest/lib/osmExtractApproaches.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const FIXTURE = join(__dirname, "../scripts/ingest/fixtures/audun-le-tiche");
const xml = readFileSync(join(FIXTURE, "roads.osm"), "utf8");
const meta = JSON.parse(readFileSync(join(FIXTURE, "radars.json"), "utf8"));

describe("dangerCorridor", () => {
  it("buffers a short path into a closed ring", () => {
    const ring = bufferApproachPath([
      [5.96, 49.45],
      [5.961, 49.451],
      [5.962, 49.452],
    ]);
    assert.ok(ring.length >= 6);
    assert.equal(ring[0][0], ring[ring.length - 1][0]);
    assert.equal(ring[0][1], ring[ring.length - 1][1]);
  });

  it("builds corridors for Audun approaches (not discs)", () => {
    const radars = meta.radars.map(
      (r: { id: string; lat: number; lon: number; bidirectional: boolean }) => ({
        id: r.id,
        lat: r.lat,
        lon: r.lon,
        bidirectional: r.bidirectional,
      }),
    );
    const approaches = extractApproachesFromOsmXml(xml, radars, {
      datasetVersion: "fixture-audun",
    });
    const corridors = corridorsForApproaches(approaches);
    assert.equal(corridors.length, approaches.length);
    assert.ok(corridors.every((c) => c.coordinates.length >= 4));
    assert.ok(corridors.some((c) => c.radar_id === "fr_radar_51515"));
    assert.equal(
      corridors.filter((c) => c.radar_id === "fr_radar_51514").length,
      2,
    );
  });

  it("skips degenerate segments but still buffers a usable path", () => {
    const ring = bufferApproachPath([
      [5.96, 49.45],
      [5.96, 49.45], // duplicate
      [5.961, 49.451],
      [5.962, 49.452],
    ]);
    assert.ok(ring.length >= 6);
    assert.equal(corridorsForApproaches([{ id: "a", radar_id: "r", coordinates: [[5.96, 49.45]] }]).length, 0);
  });

  it("mitered join on a sharp bend stays near half-width (no spike)", () => {
    const path = [
      [5.96, 49.45],
      [5.961, 49.45],
      [5.961, 49.451],
    ];
    const ring = bufferApproachPath(path, 35);
    assert.ok(ring.length >= 2 * path.length);
    // Left edge at the corner (index 1) should not fly out ≫ miter limit × 35 m.
    const corner = path[1];
    const leftCorner = ring[1];
    const dLat = ((leftCorner[1] - corner[1]) * Math.PI) / 180;
    const dLon = ((leftCorner[0] - corner[0]) * Math.PI) / 180;
    const lat = (corner[1] * Math.PI) / 180;
    const dist = 6_371_000 * 2 * Math.asin(
      Math.min(
        1,
        Math.sqrt(
          Math.sin(dLat / 2) ** 2 +
            Math.cos(lat) * Math.cos((leftCorner[1] * Math.PI) / 180) *
              Math.sin(dLon / 2) ** 2,
        ),
      ),
    );
    assert.ok(dist <= 35 * 2.5 + 2, `corner offset ${dist.toFixed(1)} m`);
  });
});
