import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  applyOverrideToRadarFields,
  manuelProvenance,
  normalizeOverrideRow,
} from "./radarOverrides.ts";

describe("radarOverrides (worker)", () => {
  it("injects manuel provenance and bidirectional", () => {
    const override = normalizeOverrideRow({
      radar_id: "fr_radar_51514",
      bidirectional: 1,
      direction: null,
      disabled: 0,
      author: "ludovic.valente@gmail.com",
      note: "D16 courbe",
      updated_at: "2026-12-26T02:45:00.000Z",
    });
    assert.ok(override);
    const applied = applyOverrideToRadarFields({
      id: "fr_radar_51514",
      bidirectional: false,
      props: { type: "ETT" },
      provenance: [{ provider: "data.gouv", external_id: "51514" }],
      override,
    });
    assert.equal(applied.drop, false);
    assert.equal(applied.bidirectional, true);
    assert.equal(
      (applied.provenance.at(-1) as { provider: string }).provider,
      "manuel",
    );
    assert.equal(manuelProvenance(override!).note, "D16 courbe");
  });

  it("marks disabled overrides for drop", () => {
    const override = normalizeOverrideRow({
      radar_id: "x",
      bidirectional: null,
      direction: null,
      disabled: 1,
      author: "a",
      note: null,
      updated_at: "2026-12-26T00:00:00Z",
    });
    const applied = applyOverrideToRadarFields({
      id: "x",
      bidirectional: false,
      props: {},
      provenance: [],
      override,
    });
    assert.equal(applied.drop, true);
  });
});
