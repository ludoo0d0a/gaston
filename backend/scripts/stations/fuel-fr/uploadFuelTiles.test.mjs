import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync, rmSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { parseInstantXml } from "./parseInstantXml.mjs";
import { buildFuelTiles } from "./buildFuelTiles.mjs";
import { FUEL_FR_PRECISION } from "./fuelFrScheme.mjs";
import { planAndUploadFuelTiles } from "./uploadFuelTiles.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const stations = parseInstantXml(
  readFileSync(join(__dirname, "fixtures/instant-sample.xml"), "utf8"),
);
const brandCatalog = JSON.parse(
  readFileSync(join(__dirname, "fixtures/brands-sample.json"), "utf8"),
);

test("fuel-fr uses geohash precision 4", () => {
  assert.equal(FUEL_FR_PRECISION, 4);
  const outDir = mkdtempSync(join(tmpdir(), "fuel-fr-prec-"));
  try {
    const { manifest } = buildFuelTiles({
      stations,
      brandCatalog,
      outDir,
      version: "prec-test",
      generatedAt: "2026-12-28T12:00:00.000Z",
    });
    assert.equal(manifest.precision, 4);
    for (const t of manifest.tiles) {
      assert.equal(t.cell.length, 4);
      assert.equal(t.precision, 4);
    }
  } finally {
    rmSync(outDir, { recursive: true, force: true });
  }
});

test("prices-mode plan never uploads brands.json", async () => {
  const outDir = mkdtempSync(join(tmpdir(), "fuel-fr-upload-"));
  try {
    const { manifest } = buildFuelTiles({
      stations,
      brandCatalog,
      outDir,
      version: "upload-test",
      generatedAt: "2026-12-28T12:00:00.000Z",
    });
    const brandsPath = join(outDir, "brands.json");
    writeFileSync(brandsPath, JSON.stringify(brandCatalog));

    const puts = [];
    const fetchImpl = async (url, init) => {
      puts.push({ url, method: init.method });
      return { ok: true, status: 200, text: async () => "", arrayBuffer: async () => new ArrayBuffer(0) };
    };

    const { plan, uploaded } = await planAndUploadFuelTiles({
      outDir,
      manifest,
      brandsPath,
      uploadBrands: false,
      previousManifest: null,
      upload: true,
      dryRun: false,
      concurrency: 4,
      accountId: "test-account",
      token: "test-token",
      fetchImpl,
    });

    assert.equal(plan.upload_brands, false);
    assert.ok(uploaded.some((u) => String(u.key).endsWith("manifest.json")));
    assert.ok(!uploaded.some((u) => String(u.key).endsWith("brands.json")));
    assert.ok(!puts.some((p) => p.url.includes("brands.json")));
  } finally {
    rmSync(outDir, { recursive: true, force: true });
  }
});

test("content-hash diff skips unchanged tiles", async () => {
  const outDir = mkdtempSync(join(tmpdir(), "fuel-fr-diff-"));
  try {
    const { manifest } = buildFuelTiles({
      stations,
      brandCatalog,
      outDir,
      version: "diff-v1",
      generatedAt: "2026-12-28T12:00:00.000Z",
    });
    const { plan } = await planAndUploadFuelTiles({
      outDir,
      manifest,
      previousManifest: manifest,
      upload: false,
      dryRun: true,
    });
    assert.equal(plan.tiles_upload, 0);
    assert.equal(plan.tiles_unchanged, manifest.tileCount);
  } finally {
    rmSync(outDir, { recursive: true, force: true });
  }
});

test("parallel upload fires PUTs for changed tiles + manifest", async () => {
  const outDir = mkdtempSync(join(tmpdir(), "fuel-fr-par-"));
  try {
    const { manifest } = buildFuelTiles({
      stations,
      brandCatalog,
      outDir,
      version: "par-v1",
      generatedAt: "2026-12-28T12:00:00.000Z",
    });
    let inflight = 0;
    let maxInflight = 0;
    const fetchImpl = async () => {
      inflight += 1;
      maxInflight = Math.max(maxInflight, inflight);
      await new Promise((r) => setTimeout(r, 15));
      inflight -= 1;
      return { ok: true, status: 200, text: async () => "" };
    };
    const { plan, uploaded } = await planAndUploadFuelTiles({
      outDir,
      manifest,
      previousManifest: null,
      upload: true,
      dryRun: false,
      concurrency: 8,
      accountId: "test-account",
      token: "test-token",
      fetchImpl,
    });
    assert.equal(plan.tiles_upload, manifest.tileCount);
    assert.equal(uploaded.length, manifest.tileCount + 1); // tiles + manifest
    if (manifest.tileCount >= 2) {
      assert.ok(maxInflight >= 2, `expected parallel PUTs, maxInflight=${maxInflight}`);
    }
  } finally {
    rmSync(outDir, { recursive: true, force: true });
  }
});
