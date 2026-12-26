import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  classifyR2Action,
  clearD1QuotaCache,
  formatParis,
  latestStorageByDb,
  nextUtcMidnight,
  pctOf,
  quotaState,
  sumR2Ops,
  utcDateString,
  worstState,
} from "./d1Quota.ts";

describe("d1Quota helpers", () => {
  it("maps pct to ok / warning / blocked", () => {
    assert.equal(quotaState(0), "ok");
    assert.equal(quotaState(79.9), "ok");
    assert.equal(quotaState(80), "warning");
    assert.equal(quotaState(99.9), "warning");
    assert.equal(quotaState(100), "blocked");
    assert.equal(quotaState(150), "blocked");
  });

  it("computes rounded percentages", () => {
    assert.equal(pctOf(0, 5_000_000), 0);
    assert.equal(pctOf(5_000_000, 5_000_000), 100);
    assert.equal(pctOf(4_000_000, 5_000_000), 80);
    assert.equal(pctOf(50_000, 100_000), 50);
  });

  it("picks worst state", () => {
    assert.equal(worstState("ok", "ok"), "ok");
    assert.equal(worstState("ok", "warning"), "warning");
    assert.equal(worstState("warning", "blocked"), "blocked");
  });

  it("formats next UTC midnight in Paris", () => {
    const now = new Date("2026-12-26T15:30:00.000Z");
    const reset = nextUtcMidnight(now);
    assert.equal(reset.toISOString(), "2026-12-27T00:00:00.000Z");
    assert.equal(utcDateString(now), "2026-12-26");
    // Winter: Paris = UTC+1
    assert.match(formatParis(reset), /27\/12\/2026/);
    assert.match(formatParis(reset), /01:00/);
  });

  it("keeps latest storage per databaseId from DESC rows", () => {
    const map = latestStorageByDb([
      {
        dimensions: { databaseId: "db-a" },
        max: { databaseSizeBytes: 100 },
      },
      {
        dimensions: { databaseId: "db-b" },
        max: { databaseSizeBytes: 50 },
      },
      {
        dimensions: { databaseId: "db-a" },
        max: { databaseSizeBytes: 999 },
      },
    ]);
    assert.equal(map.get("db-a"), 100);
    assert.equal(map.get("db-b"), 50);
  });

  it("clears module cache without throwing", () => {
    clearD1QuotaCache();
  });

  it("classifies R2 Class A / B action types", () => {
    assert.equal(classifyR2Action("PutObject"), "A");
    assert.equal(classifyR2Action("ListObjects"), "A");
    assert.equal(classifyR2Action("GetObject"), "B");
    assert.equal(classifyR2Action("HeadObject"), "B");
    assert.equal(classifyR2Action("DeleteObject"), "free");
  });

  it("sums R2 ops by class", () => {
    const { classA, classB } = sumR2Ops([
      { sum: { requests: 10 }, dimensions: { actionType: "PutObject" } },
      { sum: { requests: 5 }, dimensions: { actionType: "ListObjects" } },
      { sum: { requests: 100 }, dimensions: { actionType: "GetObject" } },
      { sum: { requests: 3 }, dimensions: { actionType: "DeleteObject" } },
    ]);
    assert.equal(classA, 15);
    assert.equal(classB, 100);
  });
});
