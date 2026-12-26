import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { cellsForBbox } from "./geohash.ts";

/** Mirror publicMapCache helpers without importing the module (avoids extensionless graph). */
function buildEtag(
  version: string,
  kind: string,
  cellsKey: string,
  extra = "",
): string {
  return `W/"${version}:${kind}:${cellsKey}:${extra}"`;
}

function etagMatches(ifNoneMatch: string | null, etag: string): boolean {
  if (!ifNoneMatch) return false;
  const wanted = etag.replace(/^W\//, "").replaceAll('"', "");
  return ifNoneMatch.split(",").some((part) => {
    const p = part.trim().replace(/^W\//, "").replaceAll('"', "");
    return p === wanted || part.trim() === etag;
  });
}

function cellsKeyForBbox(
  minLat: number,
  maxLat: number,
  minLon: number,
  maxLon: number,
): string {
  return cellsForBbox(minLat, maxLat, minLon, maxLon, 5).slice(0, 80).sort().join("+");
}

describe("publicMapCache keys", () => {
  it("builds stable sorted cells keys", () => {
    const a = cellsKeyForBbox(49.4, 49.5, 5.9, 6.0);
    const b = cellsKeyForBbox(49.4, 49.5, 5.9, 6.0);
    assert.equal(a, b);
    assert.ok(a.length > 0);
    assert.doesNotMatch(a, /,/);
  });

  it("etag changes when version changes", () => {
    const cells = "u0u1+u0u2";
    const e1 = buildEtag("1", "radar-map", cells, "lim200");
    const e2 = buildEtag("2", "radar-map", cells, "lim200");
    assert.notEqual(e1, e2);
    assert.equal(etagMatches(e1, e1), true);
    assert.equal(etagMatches(`W/"x", ${e1}`, e1), true);
    assert.equal(etagMatches(e1, e2), false);
  });
});
