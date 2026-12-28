import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import {
  parseOsmFuelGeojsonSeq,
  buildFranceChunks,
  centroidLonLat,
} from "./fetchOsmFuels.mjs";

test("public Overpass chunk helpers are retired", () => {
  assert.deepEqual(buildFranceChunks(), []);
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

test("parseOsmFuelGeojsonSeq reads brand/name/operator", async () => {
  const dir = mkdtempSync(join(tmpdir(), "osm-fuels-"));
  try {
    const path = join(dir, "fuels.geojsonseq");
    writeFileSync(
      path,
      [
        // Real osmium geojsonseq prefixes each record with RS (0x1E)
        "\u001e" +
          JSON.stringify({
            type: "Feature",
            geometry: { type: "Point", coordinates: [6.15, 49.2] },
            properties: { brand: "Auchan", name: "Auchan Semécourt", amenity: "fuel" },
          }),
        "\u001e" +
          JSON.stringify({
            type: "Feature",
            geometry: { type: "Point", coordinates: [2.35, 48.85] },
            properties: { name: "Total Energies Paris", operator: "TotalEnergies", amenity: "fuel" },
          }),
        "",
        "{not-json",
      ].join("\n"),
    );
    const fuels = await parseOsmFuelGeojsonSeq(path);
    assert.equal(fuels.length, 2);
    assert.equal(fuels[0].brand, "Auchan");
    assert.equal(fuels[0].lat, 49.2);
    assert.equal(fuels[1].name, "Total Energies Paris");
    assert.equal(fuels[1].operator, "TotalEnergies");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
