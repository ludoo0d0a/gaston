import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  zonesFromPchGeoJson,
  zonesFromOsmElements,
} from "../sources/luxembourg-radars.mjs";
import { dedupeRadars } from "./dedupe.mjs";
import { haversineM } from "./geoMath.mjs";

/** Real PCH sample (Place de l'étoile) from the data.public.lu GeoJSON schema. */
const PCH_SAMPLE = `{
  "type": "FeatureCollection",
  "name": "radars",
  "features": [
    {
      "type": "Feature",
      "geometry": { "type": "Point", "coordinates": [6.120465985298601, 49.613748873437885] },
      "properties": {
        "ID": "68",
        "TRANCON": "Place de l'étoile",
        "DIR": "Place de l'étoile",
        "DIR_": "Place de l'étoile",
        "OBJECTID_1": "651",
        "YEAR": "2021"
      }
    },
    {
      "type": "Feature",
      "geometry": { "type": "Point", "coordinates": [5.9436636, 49.500056] },
      "properties": {
        "ID": "42",
        "TRANCON": "A4 Esch-sur-Alzette",
        "DIR": "Luxembourg",
        "DIR_": "Esch-sur-Alzette",
        "OBJECTID_1": "42",
        "YEAR": "2018"
      }
    }
  ]
}`;

/**
 * Real OSM speed camera ~5 km north of Audun-le-Tiche / west of Esch
 * (node 6031549700, highway=speed_camera).
 */
const OSM_ESCH_BORDER = {
  type: "node",
  id: 6031549700,
  lat: 49.500056,
  lon: 5.9436636,
  tags: { highway: "speed_camera", enforcement: "maxspeed", maxspeed: "70" },
};

describe("luxembourg radars PCH schema", () => {
  it("maps PCH GeoJSON into standardized zones with country + provenance", () => {
    const zones = zonesFromPchGeoJson(PCH_SAMPLE, {
      importedAt: "2026-12-25T00:00:00Z",
    });
    assert.equal(zones.length, 2);
    const etoile = zones.find((z) => z.id === "lu_radar_68");
    assert.ok(etoile);
    assert.equal(etoile.props.country, "LU");
    assert.equal(etoile.props.tranche, "Place de l'étoile");
    assert.equal(etoile.props.year, "2021");
    assert.equal(etoile.source, "luxembourg-radars");
    assert.equal(etoile.props.provenance[0].provider, "data.public.lu");
  });

  it("keeps a real southern LU radar near Esch / Audun border", () => {
    const zones = zonesFromPchGeoJson(PCH_SAMPLE);
    const esch = zones.find((z) => z.id === "lu_radar_42");
    assert.ok(esch);
    // Audun-le-Tiche FR radar 51515
    const distKm =
      haversineM(esch.lat, esch.lon, 49.457781, 5.961199) / 1000;
    assert.ok(distKm < 8, `expected <8 km from Audun, got ${distKm}`);
    assert.ok(esch.lat > 49.49 && esch.lat < 49.52);
    assert.ok(esch.lon > 5.93 && esch.lon < 5.96);
  });
});

describe("luxembourg OSM complement + FR border dedup", () => {
  it("collapses OSM camera onto the matching PCH radar and keeps both sources", () => {
    const pch = zonesFromPchGeoJson(PCH_SAMPLE);
    const osm = zonesFromOsmElements([OSM_ESCH_BORDER]);
    const merged = dedupeRadars([...pch, ...osm]);
    assert.equal(merged.length, 2);
    const esch = merged.find((z) => z.id === "lu_radar_42");
    assert.ok(esch);
    const providers = esch.props.provenance.map((p) => p.provider).sort();
    assert.deepEqual(providers, ["data.public.lu", "osm"]);
  });

  it("dedupes a French border radar with a nearby LU/OSM camera under one id", () => {
    const fr = {
      id: "fr_radar_51515",
      source: "france-radars",
      kind: "speed_control",
      lat: 49.5001,
      lon: 5.9437,
      vma: 70,
      updated_at: "2026-12-25T00:00:00Z",
      props: {
        country: "FR",
        provenance: [
          {
            provider: "data.gouv",
            external_id: "51515",
            imported_at: "2026-12-25T00:00:00Z",
          },
        ],
      },
    };
    const osm = zonesFromOsmElements([OSM_ESCH_BORDER])[0];
    const merged = dedupeRadars([fr, osm]);
    assert.equal(merged.length, 1);
    assert.equal(merged[0].id, "fr_radar_51515");
    const providers = merged[0].props.provenance.map((p) => p.provider).sort();
    assert.ok(providers.includes("data.gouv"));
    assert.ok(providers.includes("osm"));
  });
});
