import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { readResponseJson, responseErrorMessage } from "./httpJson.js";

describe("readResponseJson", () => {
  it("parses JSON once without re-reading the body", async () => {
    const res = new Response(JSON.stringify({ ok: true, today: { rows_read: 1 } }), {
      status: 200,
      headers: { "content-type": "application/json" },
    });
    const data = await readResponseJson(res);
    assert.equal(data.ok, true);
    assert.equal(data.today.rows_read, 1);
    await assert.rejects(
      () => res.text(),
      /body stream already read|Body has already been read|Body is unusable|disturbed|locked/i,
    );
  });

  it("returns text slice when body is not JSON (single read)", async () => {
    const res = new Response("not-json <html>", { status: 502 });
    const data = await readResponseJson(res);
    assert.equal(data.ok, false);
    assert.match(data.message, /not-json/);
    await assert.rejects(
      () => res.text(),
      /body stream already read|Body has already been read|Body is unusable|disturbed|locked/i,
    );
  });

  it("surfaces nested Worker error.message onto data.message", async () => {
    const res = new Response(
      JSON.stringify({
        error: { code: "access_jwt_invalid", message: "Jeton Access invalide: aud" },
      }),
      { status: 401 },
    );
    const data = await readResponseJson(res);
    assert.equal(data.message, "Jeton Access invalide: aud");
  });

  it("avoids the admin.js double-read bug (json then text on non-JSON)", async () => {
    const buggy = new Response("<html>Access</html>", { status: 302 });
    await assert.rejects(async () => {
      await buggy.json().catch(async () => ({ message: await buggy.text() }));
    }, /Body has already been read|body stream already read|Body is unusable/i);

    const fixed = new Response("<html>Access</html>", { status: 302 });
    const data = await readResponseJson(fixed);
    assert.equal(data.ok, false);
    // HTML bodies are never surfaced raw — status-only message.
    assert.match(data.message, /HTTP 302 \(réponse HTML\)/);
  });
});

describe("responseErrorMessage", () => {
  it("prefers message, then nested error, then raw", () => {
    assert.equal(responseErrorMessage({ message: "a" }), "a");
    assert.equal(
      responseErrorMessage({ error: { message: "graphql denied" } }),
      "graphql denied",
    );
    assert.equal(
      responseErrorMessage({ error: "analytics_token_missing" }),
      "analytics_token_missing",
    );
    assert.equal(responseErrorMessage({ raw: "upstream boom" }), "upstream boom");
    assert.equal(responseErrorMessage(null, "fallback"), "fallback");
  });
});
