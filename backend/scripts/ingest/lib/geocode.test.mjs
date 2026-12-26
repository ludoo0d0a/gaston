import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  normalizeBanFeature,
  normalizeNominatim,
  parseBanContext,
  hasAddress,
  geocodeProviderFor,
  geocodeZones,
} from "./geocode.mjs";

describe("geocode helpers", () => {
  it("parses BAN context", () => {
    assert.deepEqual(parseBanContext("57, Moselle, Grand Est"), {
      departmentCode: "57",
      department: "Moselle",
    });
  });

  it("normalizes BAN feature", () => {
    const addr = normalizeBanFeature(
      {
        properties: {
          street: "Rue des Récollets",
          housenumber: "5",
          postcode: "57000",
          city: "Metz",
          context: "57, Moselle, Grand Est",
          label: "5 Rue des Récollets 57000 Metz",
          id: "57463_5570_00005",
          score: 0.99,
          distance: 9,
        },
      },
      { lat: 49.12, lon: 6.18, now: "2026-01-01T00:00:00.000Z" },
    );
    assert.equal(addr.street, "Rue des Récollets");
    assert.equal(addr.housenumber, "5");
    assert.equal(addr.city, "Metz");
    assert.equal(addr.department, "Moselle");
    assert.equal(addr.provider, "geopf-ban");
    assert.equal(addr.provenance.provider, "geopf-ban");
  });

  it("normalizes Nominatim payload", () => {
    const addr = normalizeNominatim(
      {
        osm_type: "way",
        osm_id: 1,
        display_name: "Boulevard de la Foire, Luxembourg",
        address: {
          road: "Boulevard de la Foire",
          city: "Luxembourg",
          county: "Canton Luxembourg",
          postcode: "1325",
        },
      },
      { lat: 49.61, lon: 6.12, now: "2026-01-01T00:00:00.000Z" },
    );
    assert.equal(addr.street, "Boulevard de la Foire");
    assert.equal(addr.city, "Luxembourg");
    assert.equal(addr.department, "Canton Luxembourg");
    assert.equal(addr.provider, "nominatim");
  });

  it("picks provider by country / id", () => {
    assert.equal(
      geocodeProviderFor({ id: "fr_radar_1", props: { country: "FR" } }),
      "geopf-ban",
    );
    assert.equal(
      geocodeProviderFor({ id: "osm_node_1", props: { country: "LU" } }),
      "nominatim",
    );
  });

  it("geocodeZones skips existing address and fills missing (mocked)", async () => {
    const zones = [
      {
        id: "fr_radar_1",
        lat: 49.12,
        lon: 6.18,
        props: {
          country: "FR",
          address: {
            city: "Metz",
            geocoded_at: "2020-01-01T00:00:00.000Z",
          },
        },
      },
      {
        id: "fr_radar_2",
        lat: 48.69,
        lon: 6.18,
        props: { country: "FR", type: "ETT" },
      },
    ];
    const fetchImpl = async () => ({
      ok: true,
      json: async () => ({
        features: [
          {
            properties: {
              street: "Avenue Foch",
              postcode: "54000",
              city: "Nancy",
              context: "54, Meurthe-et-Moselle, Grand Est",
              label: "Avenue Foch 54000 Nancy",
              id: "ban-1",
            },
          },
        ],
      }),
    });
    const { filled, skipped, failed, filledIds, zones: out } = await geocodeZones(
      zones,
      { fetchImpl, force: false },
    );
    assert.equal(skipped, 1);
    assert.equal(filled, 1);
    assert.equal(failed, 0);
    assert.ok(filledIds.has("fr_radar_2"));
    assert.equal(out[1].props.address.city, "Nancy");
    assert.ok(hasAddress(out[1].props));
  });

  it("FR falls back to Nominatim when BAN returns no feature (mocked)", async () => {
    let calls = 0;
    const fetchImpl = async (url) => {
      calls += 1;
      const href = String(url);
      if (href.includes("data.geopf.fr")) {
        return { ok: true, json: async () => ({ features: [] }) };
      }
      return {
        ok: true,
        json: async () => ({
          osm_type: "way",
          osm_id: 42,
          display_name: "N 151, Neuvy-Pailloux, Indre, France",
          address: {
            road: "N 151",
            village: "Neuvy-Pailloux",
            county: "Indre",
            postcode: "36100",
          },
        }),
      };
    };
    const { filled, failed, zones: out } = await geocodeZones(
      [{ id: "fr_radar_4219", lat: 46.9, lon: 1.88, props: { country: "FR" } }],
      { fetchImpl, force: false },
    );
    assert.equal(filled, 1);
    assert.equal(failed, 0);
    assert.equal(calls, 2);
    assert.equal(out[0].props.address.provider, "nominatim");
    assert.equal(out[0].props.address.street, "N 151");
    assert.equal(out[0].props.address.city, "Neuvy-Pailloux");
  });
});
