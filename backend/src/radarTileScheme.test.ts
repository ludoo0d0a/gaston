import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  MAX_RADARS_PER_TILE,
  R2_PREFIX,
  TILE_PRECISION,
  TILE_SCHEME,
  TILE_SPLIT_PRECISION,
  cellObjectKey,
  manifestObjectKey,
} from "./radarTileScheme.ts";

describe("radarTileScheme", () => {
  it("exports geohash-5 / split-6 constants aligned with scripts/tiles", () => {
    assert.equal(TILE_SCHEME, "geohash");
    assert.equal(TILE_PRECISION, 5);
    assert.equal(TILE_SPLIT_PRECISION, 6);
    assert.equal(MAX_RADARS_PER_TILE, 200);
    assert.equal(R2_PREFIX, "radar-tiles/v2");
    assert.equal(manifestObjectKey(), "radar-tiles/v2/manifest.json");
    assert.equal(
      cellObjectKey("v1", "u0u1v"),
      "radar-tiles/v2/v1/cells/u0u1v.json",
    );
  });
});
