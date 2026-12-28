import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseInstantXml } from "./parseInstantXml.mjs";

const __dirname = dirname(fileURLToPath(import.meta.url));
const xml = readFileSync(join(__dirname, "fixtures/instant-sample.xml"), "utf8");

test("parseInstantXml extracts stations with decimal degrees", () => {
  const stations = parseInstantXml(xml);
  assert.ok(stations.length >= 3);
  const sem = stations.find((s) => s.id === "57280001");
  assert.ok(sem);
  assert.ok(sem.lat > 49 && sem.lat < 50);
  assert.ok(sem.lon > 6 && sem.lon < 7);
  assert.equal(sem.isOnHighway, false);
  assert.ok(Array.isArray(sem.fuels));
  assert.ok(sem.fuels.length > 0);
  assert.ok(sem.fuels.every((f) => typeof f.price === "number"));
});

test("parseInstantXml reads open24h from automate-24-24", () => {
  const stations = parseInstantXml(xml);
  const with24 = stations.find((s) => s.id === "25115001");
  assert.equal(with24.open24h, true);
});

test("parseInstantXml never invents marque from pop", () => {
  const stations = parseInstantXml(xml);
  for (const s of stations) {
    assert.equal(s.brand, undefined);
  }
});
