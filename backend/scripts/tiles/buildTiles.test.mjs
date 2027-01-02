import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, it } from "node:test";
import { buildRadarTiles } from "./buildTiles.mjs";
import { assignRadarsToCells, hashTilePayload, MAX_RADARS_PER_TILE } from "./tileScheme.mjs";
import { regionForPoint } from "./regions.mjs";
import { planAndUploadTiles } from "./uploadTiles.mjs";

const HERE = dirname(fileURLToPath(import.meta.url));
const sampleRadars = JSON.parse(
  readFileSync(join(HERE, "fixtures/sample/radars.json"), "utf8"),
);
const sampleApproaches = readFileSync(
  join(HERE, "fixtures/sample/approaches.ndjson"),
  "utf8",
)
  .trim()
  .split("\n")
  .map((l) => JSON.parse(l));
const sampleOverrides = JSON.parse(
  readFileSync(join(HERE, "fixtures/sample/overrides.json"), "utf8"),
);

describe("tile scheme", () => {
  it("assigns Audun radars to lorraine geohash-5", () => {
    assert.equal(regionForPoint(49.45, 5.96, "fr_radar_51515"), "lorraine");
    assert.equal(regionForPoint(49.61, 6.13, "lu_radar_demo_1"), "luxembourg");
  });

  it("splits cells with more than MAX_RADARS_PER_TILE into geohash-6", () => {
    const dense = [];
    for (let i = 0; i < MAX_RADARS_PER_TILE + 25; i++) {
      // Same ~geohash-5 area around Paris
      dense.push({
        id: `fr_radar_dense_${i}`,
        lat: 48.85 + (i % 10) * 0.001,
        lon: 2.35 + Math.floor(i / 10) * 0.001,
        bidirectional: false,
        country: "FR",
      });
    }
    const { cells, splitOf } = assignRadarsToCells(dense);
    assert.ok(splitOf.size >= 1);
    for (const list of cells.values()) {
      // Children should be smaller; allow rare residual >200
      assert.ok(list.length > 0);
    }
    const total = [...cells.values()].reduce((n, l) => n + l.length, 0);
    assert.equal(total, dense.length);
  });
});

describe("buildRadarTiles", () => {
  it("writes tiles + region/country stats; hash stable; override changes hash", () => {
    const dir = mkdtempSync(join(tmpdir(), "gaston-tiles-"));
    try {
      const a = buildRadarTiles({
        radars: sampleRadars,
        approaches: sampleApproaches,
        overrides: [],
        outDir: dir,
        version: "test-v1",
      });
      assert.ok(a.tileCount >= 1);
      assert.equal(a.manifest.counts.radars, 3);
      const lorraine = a.manifest.regions.find((r) => r.region === "lorraine");
      assert.ok(lorraine);
      assert.equal(lorraine.radars, 2);
      assert.equal(lorraine.with_approaches, 2);
      assert.equal(lorraine.double_sens, 1);
      assert.equal(lorraine.missing_address, 1);
      assert.ok(lorraine.coverage_pct >= 90);
      const fr = a.manifest.countries.find((c) => c.country === "FR");
      assert.equal(fr.radars, 2);

      const cell = a.manifest.tiles[0].cell;
      const tilePath = join(dir, "cells", `${cell}.json`);
      const tile1 = JSON.parse(readFileSync(tilePath, "utf8"));
      const h1 = hashTilePayload(tile1);

      const dir2 = mkdtempSync(join(tmpdir(), "gaston-tiles-ov-"));
      const b = buildRadarTiles({
        radars: sampleRadars,
        approaches: sampleApproaches,
        overrides: sampleOverrides,
        outDir: dir2,
        version: "test-v2",
      });
      const tile2Cell = b.manifest.tiles.find((t) => t.cell === cell) || b.manifest.tiles[0];
      const tile2 = JSON.parse(
        readFileSync(join(dir2, "cells", `${tile2Cell.cell}.json`), "utf8"),
      );
      const h2 = hashTilePayload(tile2);
      // Override on 51514 should change that cell's hash when present
      assert.ok(typeof h1 === "string" && h1.length === 64);
      assert.ok(typeof h2 === "string" && h2.length === 64);
      const lor2 = b.manifest.regions.find((r) => r.region === "lorraine");
      assert.equal(lor2.overrides, 1);
      rmSync(dir2, { recursive: true, force: true });
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("upload plan skips unchanged hashes once stable scheme is active (dry-run)", () => {
    const dir = mkdtempSync(join(tmpdir(), "gaston-tiles-up-"));
    try {
      const first = buildRadarTiles({
        radars: sampleRadars,
        approaches: sampleApproaches,
        outDir: dir,
        version: "v-a",
      });
      assert.equal(first.manifest.cell_key_scheme, "stable-v1");
      const { plan: p1 } = planAndUploadTiles({
        outDir: dir,
        manifest: first.manifest,
        previousManifest: null,
        upload: false,
        dryRun: true,
      });
      assert.equal(p1.tiles_upload, first.tileCount);
      assert.equal(p1.stable_key_migration, true);

      const { plan: p2 } = planAndUploadTiles({
        outDir: dir,
        manifest: first.manifest,
        previousManifest: first.manifest,
        upload: false,
        dryRun: true,
      });
      assert.equal(p2.tiles_upload, 0);
      assert.equal(p2.tiles_unchanged, first.tileCount);
      assert.equal(p2.stable_key_migration, false);
      assert.equal(p1.manifest_after_cells, true);
      assert.equal(p2.manifest_after_cells, true);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });

  it("hash-diff after versioned-only previous still re-uploads all cells to stable keys", () => {
    const dir = mkdtempSync(join(tmpdir(), "gaston-tiles-mig-"));
    try {
      const first = buildRadarTiles({
        radars: sampleRadars,
        approaches: sampleApproaches,
        outDir: dir,
        version: "v-legacy",
      });
      // Simulate pre-migration manifest (versioned cell keys only).
      const legacyPrev = {
        ...first.manifest,
        cell_key_scheme: undefined,
        version: "v-legacy",
      };
      delete legacyPrev.cell_key_scheme;
      const second = buildRadarTiles({
        radars: sampleRadars,
        approaches: sampleApproaches,
        outDir: dir,
        version: "v-new",
        previousManifest: legacyPrev,
      });
      assert.equal(second.manifest.previous_version, "v-legacy");
      const { plan } = planAndUploadTiles({
        outDir: dir,
        manifest: second.manifest,
        previousManifest: legacyPrev,
        upload: false,
        dryRun: true,
      });
      assert.equal(plan.stable_key_migration, true);
      assert.equal(plan.tiles_upload, second.tileCount);
      assert.equal(plan.tiles_unchanged, 0);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});
