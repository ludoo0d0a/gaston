import test from "node:test";
import assert from "node:assert/strict";
import { findBrand, normalizeLookupKey, isGenericBrand } from "./brandNormalize.mjs";

test("normalizeLookupKey maps Super U / Système U variants", () => {
  assert.equal(normalizeLookupKey("Super U"), "superu");
  assert.equal(normalizeLookupKey("Système U"), "superu");
  assert.equal(normalizeLookupKey("Hyper U Express"), "superu");
});

test("normalizeLookupKey maps TotalEnergies / Intermarché / Leclerc", () => {
  assert.equal(normalizeLookupKey("TotalEnergies Access"), "totalenergies");
  assert.equal(normalizeLookupKey("Intermarché"), "intermarche");
  assert.equal(normalizeLookupKey("E.Leclerc"), "leclerc");
});

test("findBrand returns Gaston display names", () => {
  assert.equal(findBrand(null, "TotalEnergies"), "Total");
  assert.equal(findBrand("Station Super U Talange", null), "Super U");
  assert.equal(findBrand("VOIE ROMAINE", "Auchan"), "Auchan");
  assert.equal(findBrand("Carrefour Market Metz", null), "Carrefour");
});

test("findBrand does not invent from generic labels", () => {
  assert.equal(findBrand("Station", "Independant"), null);
  assert.equal(findBrand(null, "Autoroute"), null);
  assert.equal(isGenericBrand("sans enseigne"), true);
});
