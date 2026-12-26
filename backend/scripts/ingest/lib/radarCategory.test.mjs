import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { radarCategory, CATEGORIES } from "./radarCategory.mjs";

describe("radarCategory", () => {
  it("maps official FR data.gouv codes", () => {
    assert.equal(radarCategory({ type: "ETFR" }).id, "feu_rouge");
    assert.equal(radarCategory({ type: "ETPN" }).id, "passage_niveau");
    assert.equal(radarCategory({ type: "ETVM" }).id, "troncon");
    assert.equal(radarCategory({ type: "ETD" }).id, "discriminant");
    assert.equal(radarCategory({ type: "ETF" }).id, "fixe");
    assert.equal(radarCategory({ type: "ETT" }).id, "fixe");
    assert.equal(radarCategory({ type: "ETU" }).id, "ville");
  });

  it("uses VMA / road class for autoroute vs ville", () => {
    assert.equal(
      radarCategory({ type: "ETT", vma: 130, roadClass: "motorway" }).id,
      "autoroute",
    );
    assert.equal(
      radarCategory({ type: "ETF", vma: 50, roadClass: "residential" }).id,
      "ville",
    );
    assert.equal(
      radarCategory({ type: "FIXE", vma: 90, roadClass: "primary" }).id,
      "fixe",
    );
  });

  it("maps travaux / mobile keywords", () => {
    assert.equal(radarCategory({ type: "CHANTIER" }).id, "travaux");
    assert.equal(radarCategory({ type: "radar mobile" }).id, "mobile");
  });

  it("returns label + color for every category", () => {
    for (const c of Object.values(CATEGORIES)) {
      assert.ok(c.label.length > 3);
      assert.ok(c.color.startsWith("#"));
    }
  });
});
