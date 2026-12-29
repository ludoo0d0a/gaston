import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  formatSpeedCompact,
  formatSpeedKmH,
  isUnknownSpeed,
} from "./formatSpeed.js";

describe("formatSpeed", () => {
  it("keeps known numeric speeds", () => {
    assert.equal(isUnknownSpeed(90), false);
    assert.equal(isUnknownSpeed("130"), false);
    assert.equal(formatSpeedCompact(90), "90");
    assert.equal(formatSpeedCompact("130"), "130");
    assert.equal(formatSpeedKmH(90), "90 km/h");
    assert.equal(formatSpeedKmH("130"), "130 km/h");
  });

  it("treats null / undefined / empty as unknown", () => {
    for (const v of [null, undefined, "", "   "]) {
      assert.equal(isUnknownSpeed(v), true, String(v));
      assert.equal(formatSpeedCompact(v), "-");
      assert.equal(formatSpeedKmH(v), "- km/h");
    }
  });

  it("treats NA / N/A placeholders (any case, trimmed) as unknown", () => {
    for (const v of ["NA", "na", "Na", "N/A", "n/a", " N/A ", " NA "]) {
      assert.equal(isUnknownSpeed(v), true, v);
      assert.equal(formatSpeedCompact(v), "-");
      assert.equal(formatSpeedKmH(v), "- km/h");
    }
  });

  it("treats legacy '?' placeholder as unknown", () => {
    assert.equal(isUnknownSpeed("?"), true);
    assert.equal(formatSpeedCompact("?"), "-");
    assert.equal(formatSpeedKmH("?"), "- km/h");
  });
});

