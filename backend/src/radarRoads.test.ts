import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { encodeGeohash, cellsForBbox } from "./geohash.ts";

describe("geohash for radar roads", () => {
  it("encodes precision-5", () => {
    const h = encodeGeohash(48.693, 6.183, 5);
    assert.equal(h.length, 5);
  });

  it("covers a small bbox with cells", () => {
    const cells = cellsForBbox(48.69, 48.71, 6.17, 6.19, 5);
    assert.ok(cells.includes(encodeGeohash(48.7, 6.18, 5)));
  });
});
