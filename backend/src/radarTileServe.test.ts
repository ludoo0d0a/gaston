import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  cellKeysForLookup,
  cellObjectKey,
  cellObjectKeyVersioned,
} from "./radarTileScheme.ts";

describe("cellKeysForLookup (hash-diff orphan recovery)", () => {
  it("tries stable key before versioned prefixes", () => {
    const keys = cellKeysForLookup("u0srk", "my5byrvr-tiles", [
      "my58rlrd-tiles",
      "my5byrvr-tiles",
    ]);
    assert.deepEqual(keys, [
      cellObjectKey("u0srk"),
      cellObjectKeyVersioned("my5byrvr-tiles", "u0srk"),
      cellObjectKeyVersioned("my58rlrd-tiles", "u0srk"),
    ]);
  });

  it("dedupes fallback equal to current version", () => {
    const keys = cellKeysForLookup("u0u65", "v2", ["v2", "v1"]);
    assert.equal(keys.length, 3);
    assert.equal(keys[0], "radar-tiles/v2/cells/u0u65.json");
    assert.equal(keys[2], "radar-tiles/v2/v1/cells/u0u65.json");
  });
});
