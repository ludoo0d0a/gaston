import test from "node:test";
import assert from "node:assert/strict";
import {
  isParisNight,
  parisWallClock,
  priceSetHash,
  maxFuelMaj,
  countStationsTouchedSince,
  decidePriceRefresh,
  MIN_STATIONS_CHANGED,
  MIN_MINUTES_ANY_CHANGE,
  MAX_STALENESS_MINUTES,
} from "./priceRefreshPolicy.mjs";

test("isParisNight covers 23:00–05:59 Europe/Paris", () => {
  // 2026-12-28 is CET (UTC+1)
  assert.equal(isParisNight(new Date("2026-12-28T21:30:00Z")), false); // 22:30 Paris
  assert.equal(isParisNight(new Date("2026-12-28T22:00:00Z")), true); // 23:00 Paris
  assert.equal(isParisNight(new Date("2026-12-28T23:30:00Z")), true); // 00:30 Paris
  assert.equal(isParisNight(new Date("2026-12-29T04:59:00Z")), true); // 05:59 Paris
  assert.equal(isParisNight(new Date("2026-12-29T05:00:00Z")), false); // 06:00 Paris
  assert.equal(isParisNight(new Date("2026-12-29T10:00:00Z")), false); // 11:00 Paris
});

test("isParisNight handles CEST (UTC+2)", () => {
  // 2026-07-15 is CEST
  assert.equal(isParisNight(new Date("2026-07-15T20:30:00Z")), false); // 22:30 Paris
  assert.equal(isParisNight(new Date("2026-07-15T21:00:00Z")), true); // 23:00 Paris
  assert.equal(isParisNight(new Date("2026-07-15T03:59:00Z")), true); // 05:59 Paris
  assert.equal(isParisNight(new Date("2026-07-15T04:00:00Z")), false); // 06:00 Paris
});

test("parisWallClock returns Paris hour", () => {
  const c = parisWallClock(new Date("2026-12-28T10:15:00Z"));
  assert.equal(c.hour, 11);
  assert.equal(c.minute, 15);
  assert.equal(c.isoDate, "2026-12-28");
});

test("priceSetHash is stable and sensitive to price changes", () => {
  const a = [
    {
      id: "1",
      fuels: [
        { name: "Gazole", price: 1.5, updatedAt: "2026-12-28 10:00:00", outOfStock: false },
        { name: "E10", price: 1.6, updatedAt: "2026-12-28 10:00:00", outOfStock: false },
      ],
    },
  ];
  const b = structuredClone(a);
  assert.equal(priceSetHash(a), priceSetHash(b));
  b[0].fuels[0].price = 1.51;
  assert.notEqual(priceSetHash(a), priceSetHash(b));
});

test("countStationsTouchedSince uses maj watermark", () => {
  const stations = [
    {
      id: "a",
      fuels: [{ name: "Gazole", price: 1, updatedAt: "2026-12-28 09:00:00" }],
    },
    {
      id: "b",
      fuels: [{ name: "Gazole", price: 1, updatedAt: "2026-12-28 11:00:00" }],
    },
    {
      id: "c",
      fuels: [{ name: "Gazole", price: 1, updatedAt: "2026-12-27 08:00:00" }],
    },
  ];
  assert.equal(countStationsTouchedSince(stations, "2026-12-28 09:00:00"), 1);
  assert.equal(countStationsTouchedSince(stations, null), 3);
  assert.equal(maxFuelMaj(stations), "2026-12-28 11:00:00");
});

test("decidePriceRefresh skips at Paris night before any download", () => {
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T23:10:00Z"), // 00:10 Paris
    previousManifest: { sourceLastModified: "x" },
    sourceLastModified: "y",
  });
  assert.equal(d.action, "skip");
  assert.equal(d.reason, "paris_night");
});

test("decidePriceRefresh skips when Last-Modified unchanged (HEAD probe)", () => {
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T10:00:00Z"),
    previousManifest: { sourceLastModified: "Mon, 28 Dec 2026 09:00:00 GMT" },
    sourceLastModified: "Mon, 28 Dec 2026 09:00:00 GMT",
  });
  assert.equal(d.action, "skip");
  assert.equal(d.reason, "source_last_modified_unchanged");
});

test("decidePriceRefresh asks for download when LM changed", () => {
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T10:00:00Z"),
    previousManifest: { sourceLastModified: "old" },
    sourceLastModified: "new",
  });
  assert.equal(d.action, "probe_download");
});

test("decidePriceRefresh skips when price set hash unchanged", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.5, updatedAt: "2026-12-28 10:00:00" }],
    },
  ];
  const hash = priceSetHash(stations);
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T10:00:00Z"),
    skipNightCheck: true,
    previousManifest: {
      sourcePriceSetHash: hash,
      sourceMaxMaj: "2026-12-28 10:00:00",
      generatedAt: "2026-12-28T08:00:00.000Z",
      sourceLastModified: "lm",
    },
    sourceLastModified: "lm2",
    stations,
  });
  assert.equal(d.action, "skip");
  assert.equal(d.reason, "price_set_unchanged");
});

test("decidePriceRefresh publishes when stationsTouched >= threshold", () => {
  const prevMaj = "2026-12-28 08:00:00";
  const stations = [];
  for (let i = 0; i < MIN_STATIONS_CHANGED; i++) {
    stations.push({
      id: String(i),
      fuels: [
        {
          name: "Gazole",
          price: 1 + i * 0.001,
          updatedAt: "2026-12-28 10:00:00",
        },
      ],
    });
  }
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T09:10:00Z"), // 10:10 Paris, 10 min after publish
    skipNightCheck: true,
    previousManifest: {
      sourcePriceSetHash: "oldhash",
      sourceMaxMaj: prevMaj,
      generatedAt: "2026-12-28T09:00:00.000Z",
    },
    stations,
  });
  assert.equal(d.action, "publish");
  assert.equal(d.reason, "stations_touched_threshold");
  assert.ok(d.stationsTouched >= MIN_STATIONS_CHANGED);
});

test("decidePriceRefresh defers small changes until min interval", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.99, updatedAt: "2026-12-28 10:05:00" }],
    },
  ];
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T09:10:00Z"), // 10 min after publish
    skipNightCheck: true,
    previousManifest: {
      sourcePriceSetHash: "old",
      sourceMaxMaj: "2026-12-28 09:00:00",
      generatedAt: "2026-12-28T09:00:00.000Z",
    },
    stations,
  });
  assert.equal(d.action, "skip");
  assert.equal(d.reason, "below_change_threshold");
});

test("decidePriceRefresh still defers small changes before the longer min interval", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.99, updatedAt: "2026-12-28 10:05:00" }],
    },
  ];
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T10:00:00Z"), // 60 min after publish — below 120
    skipNightCheck: true,
    previousManifest: {
      sourcePriceSetHash: "old",
      sourceMaxMaj: "2026-12-28 09:00:00",
      generatedAt: "2026-12-28T09:00:00.000Z",
    },
    stations,
  });
  assert.equal(d.action, "skip");
  assert.equal(d.reason, "below_change_threshold");
});

test("decidePriceRefresh publishes small changes after min interval", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.99, updatedAt: "2026-12-28 10:05:00" }],
    },
  ];
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T11:05:00Z"), // 125 min after publish
    skipNightCheck: true,
    previousManifest: {
      sourcePriceSetHash: "old",
      sourceMaxMaj: "2026-12-28 09:00:00",
      generatedAt: "2026-12-28T09:00:00.000Z",
    },
    stations,
  });
  assert.equal(d.action, "publish");
  assert.equal(d.reason, "min_interval_any_change");
  assert.ok(d.minutesSincePublish >= MIN_MINUTES_ANY_CHANGE);
  assert.ok(d.minutesSincePublish < MAX_STALENESS_MINUTES);
});

test("decidePriceRefresh publishes at max staleness with any change", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.99, updatedAt: "2026-12-28 10:05:00" }],
    },
  ];
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T12:01:00Z"), // 181 min after
    skipNightCheck: true,
    previousManifest: {
      sourcePriceSetHash: "old",
      sourceMaxMaj: "2026-12-28 09:00:00",
      generatedAt: "2026-12-28T09:00:00.000Z",
    },
    stations,
  });
  assert.equal(d.action, "publish");
  assert.equal(d.reason, "max_staleness");
  assert.ok(d.minutesSincePublish >= MAX_STALENESS_MINUTES);
});

test("decidePriceRefresh publishes when no previous manifest", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.5, updatedAt: "2026-12-28 10:00:00" }],
    },
  ];
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T10:00:00Z"),
    skipNightCheck: true,
    previousManifest: null,
    stations,
  });
  assert.equal(d.action, "publish");
  assert.equal(d.reason, "no_previous_manifest");
});

test("decidePriceRefresh force publishes even when price set unchanged", () => {
  const stations = [
    {
      id: "1",
      fuels: [{ name: "Gazole", price: 1.5, updatedAt: "2026-12-28 10:00:00" }],
    },
  ];
  const hash = priceSetHash(stations);
  const d = decidePriceRefresh({
    now: new Date("2026-12-28T10:00:00Z"),
    skipNightCheck: true,
    force: true,
    previousManifest: {
      sourcePriceSetHash: hash,
      sourceMaxMaj: "2026-12-28 10:00:00",
      generatedAt: "2026-12-28T09:00:00.000Z",
      sourceLastModified: "lm",
    },
    sourceLastModified: "lm",
    stations,
  });
  assert.equal(d.action, "publish");
  assert.equal(d.reason, "forced");
});

test("MIN_MINUTES_ANY_CHANGE is longer than 45 and below staleness", () => {
  assert.ok(MIN_MINUTES_ANY_CHANGE > 45);
  assert.ok(MIN_MINUTES_ANY_CHANGE <= MAX_STALENESS_MINUTES);
  assert.equal(MIN_STATIONS_CHANGED, 25);
});
