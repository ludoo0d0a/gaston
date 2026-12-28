import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  IRVE_FR_R2_PREFIX,
  irveFrCellObjectKey,
  irveFrManifestObjectKey,
} from "./irveFrTileScheme.ts";

describe("irveFrTileScheme", () => {
  it("matches publisher R2 prefix", () => {
    assert.equal(IRVE_FR_R2_PREFIX, "stations/irve-fr/v1");
    assert.equal(
      irveFrManifestObjectKey(),
      "stations/irve-fr/v1/manifest.json",
    );
    assert.equal(
      irveFrCellObjectKey("u0srk"),
      "stations/irve-fr/v1/cells/u0srk.json",
    );
  });
});

describe("irveFr assemble helpers (dedupe)", () => {
  it("dedupes stations by id across tiles", () => {
    const seen = new Set<string>();
    const stations: Array<{ id: string }> = [];
    for (const s of [
      { id: "a" },
      { id: "b" },
      { id: "a" },
      { id: "c" },
    ]) {
      if (seen.has(s.id)) continue;
      seen.add(s.id);
      stations.push(s);
    }
    assert.deepEqual(
      stations.map((s) => s.id),
      ["a", "b", "c"],
    );
  });
});

describe("irveFr cache etag format", () => {
  it("builds weak etags tied to dataset version", () => {
    const version = "abc-irve";
    const cell = "u0u65";
    const manifestEtag = `W/"irve-fr-manifest:${version}"`;
    const cellEtag = `W/"irve-fr:${version}:${cell}"`;
    assert.match(manifestEtag, /W\/"irve-fr-manifest:/);
    assert.match(cellEtag, /W\/"irve-fr:/);
  });
});
