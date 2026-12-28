import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  FUEL_FR_PREFIX,
  FUEL_FR_PRECISION,
  clearFuelFrManifestMemory,
  fuelFrCellKey,
  fuelFrManifestKey,
} from "./fuelFrTiles.ts";

describe("fuelFrTiles keys", () => {
  it("uses isolated R2 prefix and geohash-4 precision", () => {
    clearFuelFrManifestMemory();
    assert.equal(FUEL_FR_PREFIX, "stations/fuel-fr/v1");
    assert.equal(FUEL_FR_PRECISION, 4);
    assert.equal(fuelFrManifestKey(), "stations/fuel-fr/v1/manifest.json");
    assert.equal(fuelFrCellKey("u0t9"), "stations/fuel-fr/v1/u0t9.json");
  });
});
