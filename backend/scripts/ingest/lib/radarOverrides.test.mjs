import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  applyRadarOverride,
  applyRadarOverrides,
  manuelProvenance,
  normalizeOverrideRow,
} from "./radarOverrides.mjs";

describe("radarOverrides", () => {
  it("normalizes bidirectional / disabled flags", () => {
    const o = normalizeOverrideRow({
      radar_id: "fr_radar_51514",
      bidirectional: 1,
      disabled: 0,
      author: "admin@example.com",
      note: "double sens",
      updated_at: "2026-12-26T00:00:00Z",
    });
    assert.equal(o.bidirectional, true);
    assert.equal(o.disabled, false);
    assert.equal(o.direction, null);
  });

  it("forces bidirectional over source props and adds manuel provenance", () => {
    const radar = {
      id: "fr_radar_51514",
      bidirectional: false,
      props: {
        bidirectional: false,
        provenance: [
          { provider: "data.gouv", external_id: "51514", imported_at: "2026-01-01T00:00:00Z" },
        ],
      },
    };
    const override = normalizeOverrideRow({
      radar_id: "fr_radar_51514",
      bidirectional: 1,
      disabled: 0,
      author: "ludovic.valente@gmail.com",
      note: "D16 courbe",
      updated_at: "2026-12-26T02:45:00.000Z",
    });
    const next = applyRadarOverride(radar, override);
    assert.equal(next.bidirectional, true);
    assert.equal(next.props.bidirectional, true);
    const providers = next.props.provenance.map((p) => p.provider);
    assert.deepEqual(providers, ["data.gouv", "manuel"]);
    assert.equal(next.props.provenance.at(-1).note, "D16 courbe");
  });

  it("drops disabled radars", () => {
    const radar = { id: "fr_radar_1", bidirectional: false, props: {} };
    const override = normalizeOverrideRow({
      radar_id: "fr_radar_1",
      disabled: 1,
      author: "admin@example.com",
      updated_at: "2026-12-26T00:00:00Z",
    });
    assert.equal(applyRadarOverride(radar, override), null);
    assert.deepEqual(applyRadarOverrides([radar], [override]), []);
  });

  it("leaves unset fields unchanged", () => {
    const radar = {
      id: "x",
      bidirectional: false,
      direction: "NW",
      props: { direction: "NW", provenance: [] },
    };
    const override = normalizeOverrideRow({
      radar_id: "x",
      bidirectional: null,
      direction: null,
      disabled: 0,
      author: "a",
      updated_at: "2026-12-26T00:00:00Z",
    });
    const next = applyRadarOverride(radar, override);
    assert.equal(next.bidirectional, false);
    assert.equal(next.direction, "NW");
    assert.ok(manuelProvenance(override));
  });
});
