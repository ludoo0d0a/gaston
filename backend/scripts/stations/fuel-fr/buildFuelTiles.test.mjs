import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseInstantXml } from "./parseInstantXml.mjs";
import { buildFuelTiles } from "./buildFuelTiles.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const stations = parseInstantXml(
  readFileSync(join(__dirname, "fixtures/instant-sample.xml"), "utf8"),
);
const brandCatalog = JSON.parse(
  readFileSync(join(__dirname, "fixtures/brands-sample.json"), "utf8"),
);

test("buildFuelTiles joins brands and writes manifest metrics", () => {
  const outDir = mkdtempSync(join(tmpdir(), "fuel-fr-tiles-"));
  try {
    const { manifest, enriched } = buildFuelTiles({
      stations,
      brandCatalog,
      outDir,
      version: "test-v1",
      generatedAt: "2026-12-28T12:00:00.000Z",
    });
    assert.equal(manifest.version, "test-v1");
    assert.equal(manifest.stationCount, stations.length);
    assert.ok(manifest.brandedCount >= 3);
    assert.ok(manifest.brandCoveragePct > 0);
    assert.ok(manifest.tileCount >= 1);
    assert.equal(manifest.precision, 4);
    assert.equal(manifest.tiles[0].cell.length, 4);
    const auchan = enriched.find((s) => s.id === "57280001");
    assert.equal(auchan.brand, "Auchan");
    assert.equal(auchan.source, "CloudflareFuelFr");
    assert.ok(auchan.fuels.length > 0);
    const tile = JSON.parse(
      readFileSync(join(outDir, `${manifest.tiles[0].cell}.json`), "utf8"),
    );
    assert.ok(tile.stations.length >= 1);
    assert.equal(tile.datasetVersion, "test-v1");
  } finally {
    rmSync(outDir, { recursive: true, force: true });
  }
});
