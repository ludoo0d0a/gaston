import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  CELL_KEY_SCHEME_STABLE,
  MAX_RADARS_PER_TILE,
  R2_PREFIX,
  TILE_PRECISION,
  TILE_SCHEME,
  TILE_SPLIT_PRECISION,
  cellKeysForLookup,
  cellObjectKey,
  cellObjectKeyVersioned,
  manifestFallbackVersions,
  manifestObjectKey,
} from "./radarTileScheme.ts";

describe("radarTileScheme", () => {
  it("exports geohash-5 / split-6 constants aligned with scripts/tiles", () => {
    assert.equal(TILE_SCHEME, "geohash");
    assert.equal(TILE_PRECISION, 5);
    assert.equal(TILE_SPLIT_PRECISION, 6);
    assert.equal(MAX_RADARS_PER_TILE, 200);
    assert.equal(R2_PREFIX, "radar-tiles/v2");
    assert.equal(CELL_KEY_SCHEME_STABLE, "stable-v1");
    assert.equal(manifestObjectKey(), "radar-tiles/v2/manifest.json");
    assert.equal(cellObjectKey("u0u1v"), "radar-tiles/v2/cells/u0u1v.json");
    assert.equal(
      cellObjectKeyVersioned("v1", "u0u1v"),
      "radar-tiles/v2/v1/cells/u0u1v.json",
    );
  });

  it("Metz viewport recovers via previous version key after hash-diff orphan", () => {
    // Live incident: manifest my5byrvr-tiles, Metz cell only under my58rlrd-tiles.
    const keys = cellKeysForLookup("u0srk", "my5byrvr-tiles", [
      "my58rlrd-tiles",
    ]);
    assert.ok(keys.includes("radar-tiles/v2/my58rlrd-tiles/cells/u0srk.json"));
    assert.equal(keys[0], "radar-tiles/v2/cells/u0srk.json");
  });

  it("manifestFallbackVersions feeds /v1/tiles and assembleFromTiles the same list", () => {
    assert.deepEqual(
      manifestFallbackVersions({
        version: "my5byrvr-tiles",
        previous_version: "older-tiles",
      }),
      ["older-tiles", "my58rlrd-tiles"],
    );
    assert.deepEqual(
      manifestFallbackVersions({
        version: "my5byrvr-tiles",
        previous_version: "my58rlrd-tiles",
      }),
      ["my58rlrd-tiles"],
    );
  });
});
