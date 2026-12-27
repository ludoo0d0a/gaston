/**
 * Owner stitching policy A–G regression tests.
 */
import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  chainWaysFromSeed,
  extractApproachesFromHighwayGeoJson,
  extractApproachesFromOsmXml,
  parseOsmEnforcementRelations,
  osmFrExtractUrl,
  selectApproachLegs,
  continuationScoreExtras,
  isRoundabout,
  EQUAL_SCORE_EPS,
  LINK_SCORE_PENALTY,
} from "./osmExtractApproaches.mjs";
import { bearingDeltaDeg } from "./geoMath.mjs";

function way(id, highway, coords, tags = {}) {
  const nds = coords.map((_, i) => `${id}-n${i}`);
  return {
    id: String(id),
    tags: { highway, ...tags },
    coords,
    nds,
  };
}

describe("A2 + C1: unnamed same-class + ambiguous fork stop", () => {
  it("follows same class + smallest turn when name/ref missing", () => {
    // Straight continuation (turn≈0) vs side street (turn≈90).
    const seed = way("seed", "residential", [
      [6.12, 49.61],
      [6.121, 49.61],
    ]);
    const straight = way("straight", "residential", [
      [6.121, 49.61],
      [6.123, 49.61],
    ]);
    const side = way("side", "residential", [
      [6.121, 49.61],
      [6.121, 49.612],
    ]);
    // Share endpoint node ids so the graph connects.
    straight.nds[0] = seed.nds[1];
    side.nds[0] = seed.nds[1];
    const chain = chainWaysFromSeed([seed, straight, side], seed);
    assert.ok(chain.wayIds.includes("straight"));
    assert.ok(!chain.wayIds.includes("side"));
  });

  it("stops when ≥2 candidates are within the equal-score threshold (C1)", () => {
    const seed = way("seed", "residential", [
      [6.12, 49.61],
      [6.121, 49.61],
    ]);
    // Two nearly equal forks (~45° each).
    const left = way("left", "residential", [
      [6.121, 49.61],
      [6.122, 49.6108],
    ]);
    const right = way("right", "residential", [
      [6.121, 49.61],
      [6.122, 49.6092],
    ]);
    left.nds[0] = seed.nds[1];
    right.nds[0] = seed.nds[1];
    const chain = chainWaysFromSeed([seed, left, right], seed);
    assert.deepEqual(chain.wayIds, ["seed"]);
  });
});

describe("A2 safeguards: no block loop (LU osm_node_8536558559)", () => {
  it("does not walk an unnamed residential block loop", () => {
    // Four-way unnamed block; radar on south edge. Without revisit+C1 this
    // used to fill the whole block (Lux-ville repro).
    const radar = {
      id: "osm_node_8536558559",
      lat: 49.61379,
      lon: 6.12054,
      bidirectional: false,
    };
    const geojson = JSON.stringify({
      type: "FeatureCollection",
      features: [
        {
          type: "Feature",
          properties: { id: "way/s", highway: "residential" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1195, 49.61379],
              [6.12054, 49.61379],
              [6.1215, 49.61379],
            ],
          },
        },
        {
          type: "Feature",
          properties: { id: "way/e", highway: "residential" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1215, 49.61379],
              [6.1215, 49.6145],
            ],
          },
        },
        {
          type: "Feature",
          properties: { id: "way/n", highway: "residential" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1215, 49.6145],
              [6.1195, 49.6145],
            ],
          },
        },
        {
          type: "Feature",
          properties: { id: "way/w", highway: "residential" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.1195, 49.6145],
              [6.1195, 49.61379],
            ],
          },
        },
      ],
    });
    const approaches = extractApproachesFromHighwayGeoJson(geojson, [radar], {
      datasetVersion: "test",
    });
    assert.ok(approaches.length >= 1);
    for (const a of approaches) {
      // Must not climb the north side of the block.
      for (const [, lat] of a.coordinates) {
        assert.ok(lat < 49.6142, `block loop leaked north: ${lat}`);
      }
      assert.ok(a.coordinates.length < 8, `too many verts: ${a.coordinates.length}`);
    }
  });

  it("never revisits a way/node (explicit loop edges)", () => {
    const a = way("a", "unclassified", [
      [0, 0],
      [1, 0],
    ]);
    const b = way("b", "unclassified", [
      [1, 0],
      [1, 1],
    ]);
    const c = way("c", "unclassified", [
      [1, 1],
      [0, 1],
    ]);
    const d = way("d", "unclassified", [
      [0, 1],
      [0, 0],
    ]);
    b.nds[0] = a.nds[1];
    c.nds[0] = b.nds[1];
    d.nds[0] = c.nds[1];
    d.nds[1] = a.nds[0]; // closes the loop
    const chain = chainWaysFromSeed([a, b, c, d], a);
    // Ambiguous or revisit guard must not cycle forever / include all 4.
    assert.ok(chain.wayIds.length < 4, `looped: ${chain.wayIds}`);
    assert.equal(new Set(chain.wayIds).size, chain.wayIds.length);
  });
});

describe("B1: stop at name change", () => {
  it("does not continue onto a differently named way", () => {
    const seed = way(
      "seed",
      "primary",
      [
        [6.12, 49.61],
        [6.121, 49.61],
      ],
      { name: "Boulevard Joseph II" },
    );
    const same = way(
      "same",
      "primary",
      [
        [6.121, 49.61],
        [6.123, 49.61],
      ],
      { name: "Boulevard Joseph II" },
    );
    const other = way(
      "other",
      "primary",
      [
        [6.123, 49.61],
        [6.125, 49.61],
      ],
      { name: "Avenue de la Liberté" },
    );
    same.nds[0] = seed.nds[1];
    other.nds[0] = same.nds[1];
    const chain = chainWaysFromSeed([seed, same, other], seed);
    assert.ok(chain.wayIds.includes("same"));
    assert.ok(!chain.wayIds.includes("other"));
  });
});

describe("C3: prefer non-link / non-service", () => {
  it("scores links and service worse", () => {
    assert.ok(continuationScoreExtras("primary_link") >= LINK_SCORE_PENALTY);
    assert.ok(continuationScoreExtras("service") > continuationScoreExtras("primary"));
    assert.equal(continuationScoreExtras("primary"), 0);
  });

  it("prefers primary over primary_link at a fork", () => {
    const seed = way("seed", "primary", [
      [6.12, 49.61],
      [6.121, 49.61],
    ]);
    // Both nearly straight — link penalty decides.
    const main = way("main", "primary", [
      [6.121, 49.61],
      [6.123, 49.6101],
    ]);
    const link = way("link", "primary_link", [
      [6.121, 49.61],
      [6.123, 49.6099],
    ]);
    // Class change stops primary_link under A2 (same class required).
    // So test same-class service vs residential via score helper + D1 path:
    assert.ok(
      continuationScoreExtras("primary") + 1 <
        continuationScoreExtras("primary_link"),
    );
    main.nds[0] = seed.nds[1];
    link.nds[0] = seed.nds[1];
    // primary_link is a class change → rejected entirely.
    const chain = chainWaysFromSeed([seed, main, link], seed);
    assert.ok(chain.wayIds.includes("main"));
    assert.ok(!chain.wayIds.includes("link"));
  });
});

describe("D1: never enter roundabout", () => {
  it("rejects junction=roundabout continuations", () => {
    assert.equal(isRoundabout({ junction: "roundabout" }), true);
    const seed = way("seed", "secondary", [
      [6.12, 49.61],
      [6.121, 49.61],
    ]);
    const rabout = way(
      "ra",
      "secondary",
      [
        [6.121, 49.61],
        [6.122, 49.611],
        [6.121, 49.612],
      ],
      { junction: "roundabout" },
    );
    rabout.nds[0] = seed.nds[1];
    const chain = chainWaysFromSeed([seed, rabout], seed);
    assert.deepEqual(chain.wayIds, ["seed"]);
  });

  it("does not snap seed onto a roundabout way", () => {
    const radar = { id: "r1", lat: 49.6115, lon: 6.1215 };
    const geojson = JSON.stringify({
      type: "FeatureCollection",
      features: [
        {
          type: "Feature",
          properties: {
            id: "way/ra",
            highway: "secondary",
            junction: "roundabout",
          },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.121, 49.611],
              [6.122, 49.611],
              [6.122, 49.612],
              [6.121, 49.612],
              [6.121, 49.611],
            ],
          },
        },
        {
          type: "Feature",
          properties: { id: "way/road", highway: "secondary", name: "Route" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.12, 49.6115],
              [6.1215, 49.6115],
              [6.123, 49.6115],
            ],
          },
        },
      ],
    });
    const approaches = extractApproachesFromHighwayGeoJson(geojson, [radar]);
    assert.ok(approaches.length >= 1);
    assert.notEqual(approaches[0].road_class, null);
    for (const a of approaches) {
      assert.ok(a.coordinates.every(([, lat]) => lat > 49.6112 && lat < 49.6118));
    }
  });
});

describe("length cap is per direction", () => {
  it("still grows upstream when the downstream chain already exceeds the cap", () => {
    // Motorway cap is 2 * 4000 m. Build a downstream chain longer than that
    // and a separate upstream way; the inbound side must still attach.
    const seed = way("seed", "motorway", [
      [6.16313, 49.12895],
      [6.16159, 49.12723],
    ], { ref: "A 31", name: "A31", oneway: "yes" });
    const upstream = way("up", "motorway", [
      [6.17781, 49.13817],
      [6.16313, 49.12895],
    ], { ref: "A 31", name: "A31", oneway: "yes" });
    upstream.nds[upstream.nds.length - 1] = seed.nds[0];
    const downs = [];
    let prev = seed;
    // ~0.02 deg lat ≈ 2.2 km per step; 5 steps > 8 km downstream.
    for (let i = 0; i < 5; i++) {
      const lat0 = 49.12723 - i * 0.02;
      const lat1 = lat0 - 0.02;
      const w = way(`d${i}`, "motorway", [
        [6.16159, lat0],
        [6.16159, lat1],
      ], { ref: "A 31", name: "A31", oneway: "yes" });
      w.nds[0] = prev.nds[prev.nds.length - 1];
      downs.push(w);
      prev = w;
    }
    const chain = chainWaysFromSeed([seed, upstream, ...downs], seed);
    assert.ok(chain.wayIds.includes("up"), `upstream missing: ${chain.wayIds}`);
    assert.ok(chain.coords[0][1] > 49.13, `upstream far lat ${chain.coords[0][1]}`);
  });
});

describe("E1: stay on snapped carriageway", () => {
  it("does not flip onto a parallel opposite oneway (dual carriageway)", () => {
    // Two parallel oneways that only meet via a U-turn-ish connector (large turn).
    const seed = way(
      "eastbound",
      "primary",
      [
        [6.12, 49.61],
        [6.122, 49.61],
      ],
      { oneway: "yes", name: "Avenue" },
    );
    const connector = way(
      "u-turn",
      "primary",
      [
        [6.122, 49.61],
        [6.122, 49.6105],
        [6.121, 49.6105],
      ],
      { name: "Avenue" },
    );
    const westbound = way(
      "westbound",
      "primary",
      [
        [6.121, 49.6105],
        [6.12, 49.6105],
      ],
      { oneway: "yes", name: "Avenue" },
    );
    connector.nds[0] = seed.nds[1];
    westbound.nds[0] = connector.nds[connector.nds.length - 1];
    const chain = chainWaysFromSeed([seed, connector, westbound], seed);
    assert.ok(!chain.wayIds.includes("westbound"));
  });
});

describe("F3+F1: direction / single leg (no false double sens)", () => {
  it("defaults to a single leg when bidirectional is not asserted", () => {
    const legs = [
      { bearing_deg: 10, distance_m: 800, coordinates: [[0, 0], [1, 1]] },
      { bearing_deg: 190, distance_m: 400, coordinates: [[2, 2], [1, 1]] },
    ];
    const selected = selectApproachLegs(legs, { bidirectional: false });
    assert.equal(selected.length, 1);
    assert.equal(selected[0].distance_m, 800);
  });

  it("F1 prefers the leg with the radar on the right when snaps match (Audun 51515)", () => {
    const radar = { lat: 49.457781, lon: 5.961199 };
    const legs = [
      {
        bearing_deg: 163.5,
        distance_m: 1216,
        coordinates: [
          [5.9579855, 49.4662842],
          [5.962081, 49.458161],
          [5.9617576, 49.4580331],
        ],
      },
      {
        bearing_deg: 40.9,
        distance_m: 1158,
        coordinates: [
          [5.9517212, 49.450507],
          [5.9589015, 49.4569853],
          [5.9617576, 49.4580331],
        ],
      },
    ];
    const selected = selectApproachLegs(legs, { bidirectional: false, radar });
    assert.equal(selected.length, 1);
    assert.equal(selected[0].bearing_deg, 40.9);
  });

  it("E1 oneway keeps the legal inbound even when enforcement has from+to", () => {
    const legs = [
      { bearing_deg: 210, distance_m: 223, coordinates: [[6.16, 49.13], [6.1618, 49.1273]] },
      { bearing_deg: 36, distance_m: 3943, coordinates: [[6.15, 49.10], [6.1618, 49.1273]] },
    ];
    const selected = selectApproachLegs(legs, {
      oneway: 1,
      directionBearing: 36,
      enforcement: { fromWayIds: ["1"], toWayIds: ["2"] },
      radar: { lat: 49.12731, lon: 6.1618 },
    });
    assert.equal(selected.length, 1);
    assert.equal(selected[0].bearing_deg, 36);
  });

  it("F1 prefers best snap (tip closer to radar) over a longer wrong-side leg", () => {
    const radar = { lat: 49.457781, lon: 5.961199 };
    const legs = [
      {
        bearing_deg: 163,
        distance_m: 1216,
        coordinates: [
          [5.9579, 49.4663],
          [5.9617, 49.4585],
        ],
      },
      {
        bearing_deg: 41,
        distance_m: 1158,
        coordinates: [
          [5.9517, 49.4505],
          [5.9617576, 49.4580331],
        ],
      },
    ];
    const selected = selectApproachLegs(legs, { bidirectional: false, radar });
    assert.equal(selected.length, 1);
    assert.equal(selected[0].bearing_deg, 41);
  });

  it("keeps two legs when radar.bidirectional is true", () => {
    const legs = [
      { bearing_deg: 10, distance_m: 800, coordinates: [[0, 0], [1, 1]] },
      { bearing_deg: 190, distance_m: 400, coordinates: [[2, 2], [1, 1]] },
    ];
    assert.equal(selectApproachLegs(legs, { bidirectional: true }).length, 2);
  });

  it("picks the leg matching OSM direction bearing", () => {
    const legs = [
      { bearing_deg: 20, distance_m: 500, coordinates: [[0, 0], [1, 1]] },
      { bearing_deg: 200, distance_m: 900, coordinates: [[2, 2], [1, 1]] },
    ];
    const selected = selectApproachLegs(legs, { directionBearing: 25 });
    assert.equal(selected.length, 1);
    assert.ok(bearingDeltaDeg(selected[0].bearing_deg, 20) < 5);
  });

  it("geojson extract without bidirectional emits one approach", () => {
    const radar = { id: "r", lat: 49.61, lon: 6.121 };
    const geojson = JSON.stringify({
      type: "FeatureCollection",
      features: [
        {
          type: "Feature",
          properties: { id: "way/1", highway: "primary", name: "Route", ref: "N1" },
          geometry: {
            type: "LineString",
            coordinates: [
              [6.119, 49.61],
              [6.121, 49.61],
              [6.123, 49.61],
            ],
          },
        },
      ],
    });
    const approaches = extractApproachesFromHighwayGeoJson(geojson, [radar]);
    assert.equal(approaches.length, 1);
  });
});

describe("G2: prefer enforcement relation device/from/to", () => {
  it("parses enforcement relations", () => {
    const xml = `<?xml version="1.0"?>
<osm>
  <relation id="9">
    <member type="node" ref="1" role="device"/>
    <member type="way" ref="10" role="from"/>
    <member type="way" ref="11" role="to"/>
    <tag k="type" v="enforcement"/>
    <tag k="enforcement" v="maxspeed"/>
  </relation>
</osm>`;
    const rels = parseOsmEnforcementRelations(xml);
    assert.equal(rels.length, 1);
    assert.equal(rels[0].device.ref, "1");
    assert.deepEqual(rels[0].fromWayIds, ["10"]);
    assert.deepEqual(rels[0].toWayIds, ["11"]);
  });

  it("selectApproachLegs keeps both legs when from+to present", () => {
    const legs = [
      { bearing_deg: 10, distance_m: 100, coordinates: [[0, 0], [1, 1]] },
      { bearing_deg: 190, distance_m: 100, coordinates: [[2, 2], [1, 1]] },
    ];
    const selected = selectApproachLegs(legs, {
      enforcement: { fromWayIds: ["10"], toWayIds: ["11"] },
    });
    assert.equal(selected.length, 2);
  });

  it("prefers enforcement from/to way as seed over a nearer side street", () => {
    const xml = `<?xml version="1.0" encoding="UTF-8"?>
<osm version="0.6">
  <node id="1" lat="49.61000" lon="6.12000"/>
  <node id="2" lat="49.61000" lon="6.12100"/>
  <node id="3" lat="49.61000" lon="6.12200"/>
  <node id="4" lat="49.61050" lon="6.12100"/>
  <node id="5" lat="49.61100" lon="6.12100"/>
  <node id="99" lat="49.61000" lon="6.12100"/>
  <way id="10">
    <nd ref="1"/><nd ref="2"/><nd ref="3"/>
    <tag k="highway" v="primary"/>
    <tag k="name" v="Route Nationale"/>
    <tag k="ref" v="N1"/>
  </way>
  <way id="20">
    <nd ref="4"/><nd ref="5"/>
    <tag k="highway" v="residential"/>
    <tag k="name" v="Impasse"/>
  </way>
  <relation id="9">
    <member type="node" ref="99" role="device"/>
    <member type="way" ref="10" role="from"/>
    <member type="way" ref="10" role="to"/>
    <tag k="type" v="enforcement"/>
  </relation>
</osm>`;
    // Radar sits slightly closer to the residential stub, but enforcement pins N1.
    const radar = { id: "cam", lat: 49.6102, lon: 6.12105, bidirectional: true };
    const approaches = extractApproachesFromOsmXml(xml, [radar], {
      datasetVersion: "test",
    });
    assert.ok(approaches.length >= 1);
    assert.equal(approaches[0].name, "Route Nationale");
    assert.ok((approaches[0].ref || "").includes("N1"));
  });
});

describe("Geofabrik fallback URL", () => {
  it("maps hyphenated région extracts onto the openstreetmap.fr mirror", () => {
    assert.equal(
      osmFrExtractUrl("europe/france/nord-pas-de-calais/nord-pas-de-calais-latest.osm.pbf"),
      "https://download.openstreetmap.fr/extracts/europe/france/nord_pas_de_calais-latest.osm.pbf",
    );
    assert.equal(
      osmFrExtractUrl("europe/luxembourg/luxembourg-latest.osm.pbf"),
      "https://download.openstreetmap.fr/extracts/europe/luxembourg-latest.osm.pbf",
    );
    assert.equal(
      osmFrExtractUrl("europe/france/guyane/guyane-latest.osm.pbf"),
      "https://download.openstreetmap.fr/extracts/south-america/guyane-latest.osm.pbf",
    );
    assert.equal(
      osmFrExtractUrl("europe/france/guadeloupe/guadeloupe-latest.osm.pbf"),
      "https://download.openstreetmap.fr/extracts/central-america/guadeloupe-latest.osm.pbf",
    );
    assert.equal(
      osmFrExtractUrl("europe/france/martinique/martinique-latest.osm.pbf"),
      "https://download.openstreetmap.fr/extracts/central-america/martinique-latest.osm.pbf",
    );
    assert.equal(
      osmFrExtractUrl("europe/france/reunion/reunion-latest.osm.pbf"),
      "https://download.openstreetmap.fr/extracts/africa/reunion-latest.osm.pbf",
    );
  });
});

describe("EQUAL_SCORE_EPS export", () => {
  it("is a positive threshold", () => {
    assert.ok(EQUAL_SCORE_EPS > 0);
  });
});
