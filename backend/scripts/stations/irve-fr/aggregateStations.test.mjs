import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, it } from "node:test";
import {
  parseChargePoints,
  aggregateToStations,
} from "./aggregateStations.mjs";

const HERE = dirname(fileURLToPath(import.meta.url));
const csv = readFileSync(join(HERE, "fixtures/sample/static.csv"), "utf8");

describe("parseChargePoints", () => {
  it("parses fixture PDC rows with connectors and power", () => {
    const rows = parseChargePoints(csv, "qualicharge");
    assert.equal(rows.length, 6);
    assert.equal(rows[0].stationId, "FR*STA*001");
    assert.ok(rows[0].connectors.includes("type_2"));
    assert.equal(rows[1].powerKw, 50);
  });
});

describe("aggregateToStations", () => {
  it("collapses PDCs into one station per station id", () => {
    const cps = parseChargePoints(csv, "qualicharge");
    const stations = aggregateToStations(cps, { source: "qualicharge" });
    // 3 station ids + 1 geo orphan = 4
    assert.equal(stations.length, 4);
    const metz = stations.find((s) => s.stationId === "FR*STA*001");
    assert.ok(metz);
    assert.equal(metz.chargePointCount, 2);
    assert.equal(metz.powerKwMax, 50);
    assert.ok(metz.connectors.includes("type_2"));
    assert.ok(metz.connectors.includes("combo_ccs"));
    assert.ok(metz.pdcIds.includes("FR*PDC*001"));
    assert.ok(metz.pdcIds.includes("FR*PDC*002"));
    assert.equal(metz.source, "qualicharge");

    const autoroute = stations.find((s) => s.stationId === "FR*STA*002");
    assert.equal(autoroute.isOnHighway, true);
    assert.equal(autoroute.powerKwMax, 300);
    assert.equal(autoroute.chargePointCount, 2);

    const orphan = stations.find((s) => !s.stationId);
    assert.ok(orphan);
    assert.equal(orphan.chargePointCount, 1);
    assert.ok(orphan.id.startsWith("irve-fr:geo:"));
  });

  it("dedupes by station id across duplicate keys", () => {
    const cps = parseChargePoints(csv, "qualicharge");
    const a = aggregateToStations(cps);
    const b = aggregateToStations([...cps, ...cps]);
    assert.equal(a.length, b.length);
    const metzA = a.find((s) => s.stationId === "FR*STA*001");
    const metzB = b.find((s) => s.stationId === "FR*STA*001");
    assert.equal(metzB.chargePointCount, metzA.chargePointCount * 2);
  });
});
