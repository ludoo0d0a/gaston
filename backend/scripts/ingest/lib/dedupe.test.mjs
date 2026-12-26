import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  RADAR_MATCH_M,
  dedupeApproaches,
  dedupeRadars,
  mergeOsmFallbackWithExistingLu,
  orphanRadarIds,
  osmIdsMatchingLuRadars,
  radarsMatch,
} from "./dedupe.mjs";

function approach(partial) {
  return {
    provider: "osm",
    radar_id: "fr_radar_51515",
    provider_feature_id: "way/1",
    direction: "toward_radar",
    approach_bearing_deg: 27,
    distance_m: 800,
    coordinates: [
      [5.95, 49.44],
      [5.96, 49.45],
    ],
    radar_lat: 49.457781,
    radar_lon: 5.961199,
    dataset_version: "v1",
    updated_at: "2026-12-25T00:00:00Z",
    attribution: "© OpenStreetMap contributors",
    ...partial,
  };
}

describe("dedupeApproaches", () => {
  it("merges OSM and Overture legs of the same direction and keeps both sources", () => {
    const merged = dedupeApproaches([
      approach({ provider: "osm", provider_feature_id: "way/1", distance_m: 400 }),
      approach({
        provider: "overture",
        provider_feature_id: "overture/abc",
        approach_bearing_deg: 30,
        distance_m: 1500,
        dataset_version: "2026-12-16.0",
        updated_at: "2026-12-25T01:00:00Z",
        attribution: "© Overture Maps Foundation",
      }),
    ]);
    assert.equal(merged.length, 1);
    assert.equal(merged[0].distance_m, 1500);
    const providers = merged[0].provenance.map((p) => p.provider).sort();
    assert.deepEqual(providers, ["osm", "overture"]);
  });

  it("keeps opposite directions apart", () => {
    const merged = dedupeApproaches([
      approach({ approach_bearing_deg: 27 }),
      approach({ approach_bearing_deg: 207, provider_feature_id: "way/2" }),
    ]);
    assert.equal(merged.length, 2);
  });

  it("is idempotent on re-import", () => {
    const once = dedupeApproaches([
      approach({ provider: "osm" }),
      approach({
        provider: "overture",
        provider_feature_id: "overture/abc",
        approach_bearing_deg: 28,
      }),
    ]);
    const twice = dedupeApproaches(once);
    assert.equal(twice.length, 1);
    assert.equal(twice[0].id, once[0].id);
    assert.equal(twice[0].provenance.length, once[0].provenance.length);
  });
});

describe("dedupeRadars", () => {
  it("collapses a data.gouv radar and a nearby OSM camera into one id", () => {
    const rows = dedupeRadars([
      {
        id: "fr_radar_51515",
        source: "france-radars",
        kind: "speed_control",
        lat: 49.457781,
        lon: 5.961199,
        vma: 70,
        updated_at: "2026-12-25T00:00:00Z",
        props: {
          provenance: [
            { provider: "data.gouv", external_id: "51515", imported_at: "2026-12-25T00:00:00Z" },
          ],
        },
      },
      {
        id: "osm_node_999",
        source: "osm",
        kind: "speed_control",
        lat: 49.4579,
        lon: 5.9613,
        vma: null,
        updated_at: "2026-12-25T02:00:00Z",
        props: {
          provenance: [
            { provider: "osm", external_id: "node/999", imported_at: "2026-12-25T02:00:00Z" },
          ],
        },
      },
    ]);
    assert.equal(rows.length, 1);
    assert.equal(rows[0].id, "fr_radar_51515");
    const providers = rows[0].props.provenance.map((p) => p.provider).sort();
    assert.deepEqual(providers, ["data.gouv", "osm"]);
  });

  it("merges PCH and OSM LU cameras within the match radius and keeps both sources", () => {
    const rows = dedupeRadars([
      {
        id: "lu_radar_14",
        source: "luxembourg-radars",
        kind: "speed_control",
        lat: 49.59336,
        lon: 6.01819,
        updated_at: "2026-12-26T00:00:00Z",
        props: {
          type: "FIXE",
          provenance: [
            { provider: "data.public.lu", external_id: "14", imported_at: "2026-12-26T00:00:00Z" },
          ],
        },
      },
      {
        id: "osm_node_3983763294",
        source: "osm",
        kind: "speed_control",
        lat: 49.59342,
        lon: 6.019,
        updated_at: "2026-12-26T00:00:00Z",
        props: {
          type: "FIXE",
          provenance: [
            { provider: "osm", external_id: "node/3983763294", imported_at: "2026-12-26T00:00:00Z" },
          ],
        },
      },
    ]);
    assert.equal(rows.length, 1);
    assert.equal(rows[0].id, "lu_radar_14");
    assert.equal(rows[0].source, "luxembourg-radars");
    const providers = rows[0].props.provenance.map((p) => p.provider).sort();
    assert.deepEqual(providers, ["data.public.lu", "osm"]);
    assert.ok(radarsMatch(rows[0], { id: "x", lat: 49.59336, lon: 6.01819, props: { type: "FIXE" } }));
    assert.ok(RADAR_MATCH_M >= 100);
  });

  it("merges OSM-only fallback onto existing lu_radar ids", () => {
    const existing = [
      {
        id: "lu_radar_42",
        source: "luxembourg-radars",
        lat: 49.500056,
        lon: 5.9436636,
        props: {
          type: "FIXE",
          provenance: [{ provider: "data.public.lu", external_id: "42" }],
        },
      },
    ];
    const incoming = [
      {
        id: "osm_node_6031549700",
        source: "luxembourg-radars",
        lat: 49.500056,
        lon: 5.9436636,
        props: {
          type: "FIXE",
          provenance: [{ provider: "osm", external_id: "node/6031549700" }],
        },
      },
      {
        id: "osm_node_unmatched",
        source: "luxembourg-radars",
        lat: 49.7,
        lon: 6.2,
        props: { type: "FIXE", provenance: [{ provider: "osm", external_id: "node/x" }] },
      },
    ];
    const merged = mergeOsmFallbackWithExistingLu(incoming, existing);
    const ids = merged.rows.map((z) => z.id).sort();
    assert.deepEqual(ids, ["lu_radar_42", "osm_node_unmatched"]);
    assert.deepEqual(merged.dropIds, ["osm_node_6031549700"]);
    const pch = merged.rows.find((z) => z.id === "lu_radar_42");
    const providers = pch.props.provenance.map((p) => p.provider).sort();
    assert.deepEqual(providers, ["data.public.lu", "osm"]);
  });

  it("flags osm_node rows that sit on a lu_radar even if just upserted", () => {
    const stale = osmIdsMatchingLuRadars(
      [
        { id: "osm_node_8536558559", lat: 49.61375, lon: 6.12047, props: { type: "FIXE" } },
        { id: "osm_node_far", lat: 49.8, lon: 6.3, props: { type: "FIXE" } },
      ],
      [{ id: "lu_radar_68", lat: 49.613748873437885, lon: 6.120465985298601, props: { type: "FIXE" } }],
    );
    assert.deepEqual(stale, ["osm_node_8536558559"]);
    const unmatched = osmIdsMatchingLuRadars(
      [{ id: "osm_node_122372115", lat: 49.4779779, lon: 6.3604736 }],
      [
        { id: "lu_radar_15", lat: 49.55, lon: 6.25, props: { type: "FIXE" } },
        { id: "osm_node_122372115", lat: 49.4779779, lon: 6.3604736 },
      ],
    );
    assert.deepEqual(unmatched, []);
  });

  it("reports orphaned osm ids after merge", () => {
    const before = [
      { id: "lu_radar_12", lat: 1, lon: 1 },
      { id: "osm_node_1", lat: 1, lon: 1 },
    ];
    const after = [{ id: "lu_radar_12", lat: 1, lon: 1 }];
    assert.deepEqual(orphanRadarIds(before, after), ["osm_node_1"]);
  });

  it("re-import of the same data.gouv id stays a single provenance entry", () => {
    const row = {
      id: "fr_radar_51515",
      source: "france-radars",
      kind: "speed_control",
      lat: 49.457781,
      lon: 5.961199,
      updated_at: "2026-12-25T03:00:00Z",
      props: {
        provenance: [
          { provider: "data.gouv", external_id: "51515", imported_at: "2026-12-25T03:00:00Z" },
        ],
      },
    };
    const again = {
      ...row,
      updated_at: "2026-12-25T04:00:00Z",
      props: {
        provenance: [
          { provider: "data.gouv", external_id: "51515", imported_at: "2026-12-25T04:00:00Z" },
        ],
      },
    };
    const once = dedupeRadars([row, again]);
    const twice = dedupeRadars(once);
    assert.equal(twice.length, 1);
    assert.equal(twice[0].props.provenance.length, 1);
    assert.equal(twice[0].props.provenance[0].imported_at, "2026-12-25T04:00:00Z");
  });
});
