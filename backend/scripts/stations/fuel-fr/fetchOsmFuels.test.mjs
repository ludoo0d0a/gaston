import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import {
  parseOsmFuelGeojsonSeq,
  buildFranceChunks,
  centroidLonLat,
  regionPbfUrls,
} from "./fetchOsmFuels.mjs";

test("public Overpass chunk helpers are retired", () => {
  assert.deepEqual(buildFranceChunks(), []);
});

test("regionPbfUrls prefers Geofabrik then openstreetmap.fr", () => {
  const urls = regionPbfUrls("alsace");
  assert.ok(urls[0].includes("geofabrik.de"));
  assert.ok(urls[1].includes("openstreetmap.fr"));
  assert.ok(urls[1].includes("/alsace-latest.osm.pbf"));
});

test("centroidLonLat handles Point LineString MultiPolygon", () => {
  assert.deepEqual(
    centroidLonLat({ type: "Point", coordinates: [6.1, 49.2] }),
    { lat: 49.2, lon: 6.1 },
  );
  const line = centroidLonLat({
    type: "LineString",
    coordinates: [
      [1, 2],
      [3, 4],
      [5, 6],
    ],
  });
  assert.deepEqual(line, { lat: 4, lon: 3 });
  const mp = centroidLonLat({
    type: "MultiPolygon",
    coordinates: [
      [
        [
          [0, 0],
          [2, 0],
          [2, 2],
          [0, 2],
          [0, 0],
        ],
      ],
    ],
  });
  assert.equal(mp.lat, 0.8);
  assert.equal(mp.lon, 0.8);
});

test("parseOsmFuelGeojsonSeq reads brand/name/ref and dedupes by osm id", async () => {
  const dir = mkdtempSync(join(tmpdir(), "osm-fuels-"));
  try {
    const path = join(dir, "fuels.geojsonseq");
    writeFileSync(
      path,
      [
        "\u001e" +
          JSON.stringify({
            type: "Feature",
            geometry: { type: "Point", coordinates: [6.15, 49.2] },
            properties: {
              type: "node",
              id: 42,
              brand: "Auchan",
              name: "Auchan Semécourt",
              amenity: "fuel",
              "ref:FR:prix-carburants": "57280001",
            },
          }),
        // Duplicate same OSM id (e.g. export quirk) — should keep one
        "\u001e" +
          JSON.stringify({
            type: "Feature",
            geometry: { type: "Point", coordinates: [6.1501, 49.2001] },
            properties: {
              type: "node",
              id: 42,
              brand: "Auchan",
              name: "Auchan Dup",
              amenity: "fuel",
              "ref:FR:prix-carburants": "57280001",
            },
          }),
        "\u001e" +
          JSON.stringify({
            type: "Feature",
            geometry: { type: "Point", coordinates: [2.35, 48.85] },
            properties: {
              type: "way",
              id: 99,
              name: "Total Energies Paris",
              operator: "TotalEnergies",
              amenity: "fuel",
            },
          }),
        "",
        "{not-json",
      ].join("\n"),
    );
    const fuels = await parseOsmFuelGeojsonSeq(path);
    assert.equal(fuels.length, 2);
    const auchan = fuels.find((f) => f.osmId === "42");
    assert.equal(auchan.brand, "Auchan");
    assert.equal(auchan.refPrixCarburants, "57280001");
    assert.equal(auchan.lat, 49.2);
    const total = fuels.find((f) => f.osmId === "99");
    assert.equal(total.name, "Total Energies Paris");
    assert.equal(total.operator, "TotalEnergies");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
