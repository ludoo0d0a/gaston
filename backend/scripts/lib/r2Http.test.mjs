import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import {
  r2ObjectUrl,
  mapPool,
  r2PutObject,
  r2PutFiles,
  r2GetJson,
  DEFAULT_R2_CONCURRENCY,
} from "./r2Http.mjs";

test("r2ObjectUrl encodes bucket and object key", () => {
  const url = r2ObjectUrl("acc123", "gaston-dumps", "stations/fuel-fr/v1/u0t9.json");
  assert.equal(
    url,
    "https://api.cloudflare.com/client/v4/accounts/acc123/r2/buckets/gaston-dumps/objects/stations%2Ffuel-fr%2Fv1%2Fu0t9.json",
  );
});

test("mapPool respects concurrency bound", async () => {
  let inflight = 0;
  let maxInflight = 0;
  const items = Array.from({ length: 12 }, (_, i) => i);
  await mapPool(items, 3, async () => {
    inflight += 1;
    maxInflight = Math.max(maxInflight, inflight);
    await new Promise((r) => setTimeout(r, 20));
    inflight -= 1;
  });
  assert.equal(maxInflight, 3);
  assert.ok(DEFAULT_R2_CONCURRENCY >= 16);
});

test("r2PutObject PUTs with Bearer auth and retries 503", async () => {
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, method: init.method, auth: init.headers.Authorization });
    if (calls.length === 1) {
      return {
        ok: false,
        status: 503,
        text: async () => "unavailable",
      };
    }
    return { ok: true, status: 200, text: async () => "" };
  };
  const result = await r2PutObject({
    bucket: "gaston-dumps",
    key: "stations/fuel-fr/v1/a.json",
    body: '{"ok":true}',
    accountId: "acc",
    token: "tok",
    fetchImpl,
    retries: 2,
  });
  assert.equal(result.key, "stations/fuel-fr/v1/a.json");
  assert.equal(calls.length, 2);
  assert.equal(calls[0].auth, "Bearer tok");
  assert.match(calls[0].url, /objects\/stations%2Ffuel-fr%2Fv1%2Fa\.json$/);
});

test("r2PutFiles uploads in parallel and skips dry-run", async () => {
  const dir = mkdtempSync(join(tmpdir(), "r2-put-"));
  try {
    const a = join(dir, "a.json");
    const b = join(dir, "b.json");
    writeFileSync(a, "{}");
    writeFileSync(b, "{}");
    const dry = await r2PutFiles({
      bucket: "gaston-dumps",
      items: [
        { key: "k/a.json", localPath: a },
        { key: "k/b.json", localPath: b },
      ],
      dryRun: true,
    });
    assert.equal(dry.length, 2);
    assert.equal(dry[0].dry_run, true);

    const seen = [];
    const fetchImpl = async (_url, init) => {
      seen.push(init.method);
      return { ok: true, status: 200, text: async () => "" };
    };
    const uploaded = await r2PutFiles({
      bucket: "gaston-dumps",
      items: [
        { key: "k/a.json", localPath: a },
        { key: "k/b.json", localPath: b },
      ],
      concurrency: 2,
      accountId: "acc",
      token: "tok",
      fetchImpl,
    });
    assert.equal(uploaded.length, 2);
    assert.deepEqual(seen, ["PUT", "PUT"]);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("r2GetJson returns null on 404", async () => {
  const fetchImpl = async () => ({
    ok: false,
    status: 404,
    arrayBuffer: async () => new ArrayBuffer(0),
  });
  const json = await r2GetJson({
    bucket: "gaston-dumps",
    key: "missing.json",
    accountId: "acc",
    token: "tok",
    fetchImpl,
  });
  assert.equal(json, null);
});
