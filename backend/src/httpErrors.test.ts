import assert from "node:assert/strict";
import { describe, it } from "node:test";
import {
  classifyWorkerError,
  secondsUntilUtcMidnight,
  workerErrorResponse,
} from "./httpErrors.ts";

describe("classifyWorkerError", () => {
  it("maps D1 daily read cap to d1_quota_exceeded + 503", () => {
    const c = classifyWorkerError(
      new Error("D1_ERROR: Exceeded daily row read limit (code: 7500)"),
      new Date("2026-12-26T12:00:00.000Z"),
    );
    assert.equal(c.status, 503);
    assert.equal(c.code, "d1_quota_exceeded");
    assert.ok(c.retry_after && c.retry_after > 0);
    assert.match(c.message, /Quota D1|Paris/i);
  });

  it("maps generic D1 errors to d1_unavailable", () => {
    const c = classifyWorkerError(new Error("D1_ERROR: network"));
    assert.equal(c.code, "d1_unavailable");
    assert.equal(c.status, 503);
  });

  it("maps unknown errors to internal_error 500", () => {
    const c = classifyWorkerError(new Error("boom"));
    assert.equal(c.code, "internal_error");
    assert.equal(c.status, 500);
  });
});

describe("workerErrorResponse", () => {
  it("returns JSON body and Retry-After (never plain 1101 text)", async () => {
    const res = workerErrorResponse(
      new Error("code: 7500 daily row read limit"),
      new Date("2026-12-26T23:00:00.000Z"),
    );
    assert.equal(res.status, 503);
    assert.equal(res.headers.get("content-type")?.includes("json"), true);
    assert.ok(Number(res.headers.get("retry-after")) > 0);
    const body = (await res.json()) as {
      code: string;
      error: { code: string; message: string };
    };
    assert.equal(body.code, "d1_quota_exceeded");
    assert.equal(body.error.code, "d1_quota_exceeded");
    assert.match(body.error.message, /Quota D1/i);
  });
});

describe("secondsUntilUtcMidnight", () => {
  it("is positive and under 24h", () => {
    const s = secondsUntilUtcMidnight(new Date("2026-12-26T12:00:00.000Z"));
    assert.ok(s > 0 && s <= 86400);
  });
});
