import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, it } from "node:test";
import {
  parseChargePoints,
  aggregateToStations,
} from "./aggregateStations.mjs";
import { buildIrveFrTiles } from "./buildTiles.mjs";
import {
  assignStationsToCells,
  hashTilePayload,
  MAX_STATIONS_PER_TILE,
  R2_PREFIX,
  cellObjectKey,
  manifestObjectKey,
} from "./tileScheme.mjs";
import { planAndUploadTiles } from "./uploadTiles.mjs";

const HERE = dirname(fileURLToPath(import.meta.url));
const csv = readFileSync(join(HERE, "fixtures/sample/static.csv"), "utf8");

describe("irve-fr tile scheme", () => {
  it("uses stations/irve-fr/v1 R2 keys", () => {
    assert.equal(manifestObjectKey(), "stations/irve-fr/v1/manifest.json");
    assert.equal(cellObjectKey("u0u65"), "stations/irve-fr/v1/cells/u0u65.json");
    assert.equal(R2_PREFIX, "stations/irve-fr/v1");
  });

  it("splits oversized cells to geohash-6", () => {
    const dense = [];
    // Keep all points inside one geohash-5 (~4.9 km) around Paris center.
    for (let i = 0; i < MAX_STATIONS_PER_TILE + 25; i++) {
      dense.push({
        id: `irve-fr:dense_${i}`,
        lat: 48.8566 + (i % 20) * 0.00005,
        lon: 2.3522 + Math.floor(i / 20) * 0.00005,
        chargePointCount: 1,
      });
    }
    const { cells, splitOf } = assignStationsToCells(dense);
    assert.ok(splitOf.size >= 1);
    const total = [...cells.values()].reduce((n, l) => n + l.length, 0);
    assert.equal(total, dense.length);
  });
});

describe("buildIrveFrTiles", () => {
  it("writes tiles + manifest with stable hashes", async () => {
    const dir = mkdtempSync(join(tmpdir(), "gaston-irve-fr-"));
    try {
      const stations = aggregateToStations(
        parseChargePoints(csv, "qualicharge"),
        { source: "qualicharge" },
      );
      const a = buildIrveFrTiles({
        stations,
        chargePointCount: 6,
        outDir: dir,
        version: "test-irve-v1",
      });
      assert.ok(a.tileCount >= 1);
      assert.equal(a.stationCount, 4);
      assert.equal(a.manifest.counts.charge_points, 6);
      assert.equal(a.manifest.counts.stations, 4);

      const cell = a.manifest.tiles[0].cell;
      const tile = JSON.parse(
        readFileSync(join(dir, "cells", `${cell}.json`), "utf8"),
      );
      assert.ok(Array.isArray(tile.stations));
      assert.equal(tile.hash, hashTilePayload(tile));

      const b = buildIrveFrTiles({
        stations,
        chargePointCount: 6,
        outDir: join(dir, "b"),
        version: "test-irve-v2",
        previousManifest: a.manifest,
      });
      // Same station content → same cell hashes
      const hashByCell = new Map(a.manifest.tiles.map((t) => [t.cell, t.hash]));
      for (const t of b.manifest.tiles) {
        assert.equal(t.hash, hashByCell.get(t.cell));
      }
      assert.equal(b.manifest.previous_version, "test-irve-v1");

      const { plan } = await planAndUploadTiles({
        outDir: dir,
        manifest: b.manifest,
        previousManifest: a.manifest,
        upload: false,
        dryRun: true,
      });
      assert.equal(plan.tiles_upload, 0);
      assert.equal(plan.tiles_unchanged, b.manifest.tiles.length);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
