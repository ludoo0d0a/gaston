import test from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { createHash } from "node:crypto";
import {
  r2ObjectUrl,
  r2S3ObjectUrl,
  encodeR2ObjectKey,
  mapPool,
  r2PutObject,
  r2PutFiles,
  r2GetJson,
  deriveR2S3Credentials,
  clearR2S3CredentialCache,
  signS3Request,
  SlidingWindowRateLimiter,
  DEFAULT_R2_CONCURRENCY,
} from "./r2Http.mjs";

test("encodeR2ObjectKey keeps slashes literal (never %2F)", () => {
  assert.equal(
    encodeR2ObjectKey("stations/fuel-fr/v1/u0t9.json"),
    "stations/fuel-fr/v1/u0t9.json",
  );
  assert.equal(
    encodeR2ObjectKey("stations/fuel-fr/v1/brands.json"),
    "stations/fuel-fr/v1/brands.json",
  );
  assert.ok(!encodeR2ObjectKey("a/b/c").includes("%2F"));
  // Non-slash reserved chars still encoded
  assert.equal(encodeR2ObjectKey("a b/c"), "a%20b/c");
});

test("r2ObjectUrl encodes path segments separately", () => {
  const url = r2ObjectUrl("acc123", "gaston-dumps", "stations/fuel-fr/v1/u0t9.json");
  assert.equal(
    url,
    "https://api.cloudflare.com/client/v4/accounts/acc123/r2/buckets/gaston-dumps/objects/stations/fuel-fr/v1/u0t9.json",
  );
  assert.ok(!url.includes("%2F"));
  assert.match(url, /objects\/stations\/fuel-fr\/v1\/u0t9\.json$/);
});

test("r2S3ObjectUrl uses account endpoint with segment-encoded key", () => {
  const url = r2S3ObjectUrl(
    "acc123",
    "gaston-dumps",
    "stations/fuel-fr/v1/manifest.json",
  );
  assert.equal(
    url,
    "https://acc123.r2.cloudflarestorage.com/gaston-dumps/stations/fuel-fr/v1/manifest.json",
  );
  assert.ok(!url.includes("%2F"));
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

test("SlidingWindowRateLimiter caps requests in window", async () => {
  let fakeNow = 1_000_000;
  const sleeps = [];
  const limiter = new SlidingWindowRateLimiter({
    max: 3,
    windowMs: 1000,
    now: () => fakeNow,
    sleepFn: async (ms) => {
      sleeps.push(ms);
      fakeNow += ms;
    },
  });
  await limiter.acquire();
  await limiter.acquire();
  await limiter.acquire();
  assert.equal(sleeps.length, 0);
  // 4th must wait
  const p = limiter.acquire();
  await p;
  assert.ok(sleeps.length >= 1);
});

test("deriveR2S3Credentials uses token id + SHA-256 of token value", async () => {
  clearR2S3CredentialCache();
  const token = "cf-test-token-value";
  const fetchImpl = async (url) => {
    if (url.includes("/user/tokens/verify")) {
      return {
        ok: true,
        json: async () => ({ success: true, result: { id: "token-id-abc", status: "active" } }),
      };
    }
    return { ok: false, json: async () => ({}) };
  };
  const creds = await deriveR2S3Credentials({
    accountId: "acc",
    token,
    fetchImpl,
  });
  assert.equal(creds.accessKeyId, "token-id-abc");
  assert.equal(
    creds.secretAccessKey,
    createHash("sha256").update(token).digest("hex"),
  );
  assert.equal(creds.accountId, "acc");
});

test("signS3Request produces AWS4-HMAC-SHA256 Authorization", () => {
  const signed = signS3Request({
    method: "PUT",
    url: "https://acc.r2.cloudflarestorage.com/gaston-dumps/stations/fuel-fr/v1/a.json",
    accessKeyId: "AKID",
    secretAccessKey: "secret",
    body: "{}",
    contentType: "application/json",
    amzDate: "20261228T120000Z",
  });
  assert.match(signed.headers.authorization, /^AWS4-HMAC-SHA256 Credential=AKID\//);
  assert.equal(signed.headers["x-amz-date"], "20261228T120000Z");
  assert.equal(signed.amzDate, "20261228T120000Z");
});

test("r2PutObject prefers S3 transport when creds available", async () => {
  clearR2S3CredentialCache();
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, method: init.method, auth: init.headers.authorization || init.headers.Authorization });
    if (url.includes("/user/tokens/verify")) {
      return {
        ok: true,
        json: async () => ({ result: { id: "tok-1" } }),
      };
    }
    // S3 PUT
    return { ok: true, status: 200, text: async () => "" };
  };
  const result = await r2PutObject({
    bucket: "gaston-dumps",
    key: "stations/fuel-fr/v1/a.json",
    body: '{"ok":true}',
    accountId: "acc",
    token: "tok-value",
    fetchImpl,
  });
  assert.equal(result.transport, "s3");
  assert.equal(result.key, "stations/fuel-fr/v1/a.json");
  const put = calls.find((c) => c.method === "PUT");
  assert.ok(put);
  assert.match(put.url, /acc\.r2\.cloudflarestorage\.com\/gaston-dumps\/stations\/fuel-fr\/v1\/a\.json$/);
  assert.match(put.auth, /^AWS4-HMAC-SHA256 /);
  assert.ok(!put.url.includes("%2F"));
});

test("r2PutObject falls back to REST with literal slash keys when verify fails", async () => {
  clearR2S3CredentialCache();
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, method: init.method });
    if (url.includes("/tokens/verify")) {
      return { ok: false, status: 403, json: async () => ({}) };
    }
    return { ok: true, status: 200, text: async () => "" };
  };
  const result = await r2PutObject({
    bucket: "gaston-dumps",
    key: "stations/fuel-fr/v1/brands.json",
    body: "{}",
    accountId: "acc",
    token: "tok",
    fetchImpl,
  });
  assert.equal(result.transport, "rest");
  const put = calls.find((c) => c.method === "PUT");
  assert.ok(put.url.includes("/objects/stations/fuel-fr/v1/brands.json"));
  assert.ok(!put.url.includes("%2F"));
});

test("r2PutObject falls back to REST when verify ok but S3 returns 403", async () => {
  clearR2S3CredentialCache();
  const calls = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, method: init?.method || "GET" });
    if (url.includes("/tokens/verify")) {
      return {
        ok: true,
        json: async () => ({ result: { id: "tok-id" } }),
      };
    }
    if (url.includes("r2.cloudflarestorage.com")) {
      return {
        ok: false,
        status: 403,
        text: async () => "SignatureDoesNotMatch",
      };
    }
    // REST fallback
    return { ok: true, status: 200, text: async () => "" };
  };
  const transport = {
    mode: "s3",
    creds: {
      accessKeyId: "tok-id",
      secretAccessKey: "deadbeef",
      accountId: "acc",
    },
    accountId: "acc",
    token: "tok-value",
  };
  const result = await r2PutObject({
    bucket: "gaston-dumps",
    key: "stations/fuel-fr/v1/u0t9.json",
    body: "{}",
    accountId: "acc",
    token: "tok-value",
    fetchImpl,
    transport,
    retries: 0,
  });
  assert.equal(result.transport, "rest");
  assert.equal(transport.mode, "rest");
  const restPut = calls.find(
    (c) => c.method === "PUT" && c.url.includes("api.cloudflare.com"),
  );
  assert.ok(restPut);
  assert.ok(restPut.url.includes("/objects/stations/fuel-fr/v1/u0t9.json"));
  assert.ok(!restPut.url.includes("%2F"));
});

test("r2PutFiles switches remaining uploads to REST after S3 403", async () => {
  clearR2S3CredentialCache();
  const dir = mkdtempSync(join(tmpdir(), "r2-fallback-"));
  try {
    const a = join(dir, "a.json");
    const b = join(dir, "b.json");
    writeFileSync(a, "{}");
    writeFileSync(b, "{}");
    let s3Puts = 0;
    let restPuts = 0;
    const fetchImpl = async (url, init) => {
      if (url.includes("/tokens/verify")) {
        return { ok: true, json: async () => ({ result: { id: "id1" } }) };
      }
      if (url.includes("r2.cloudflarestorage.com")) {
        s3Puts += 1;
        return {
          ok: false,
          status: 403,
          text: async () => "AccessDenied",
        };
      }
      restPuts += 1;
      return { ok: true, status: 200, text: async () => "" };
    };
    const uploaded = await r2PutFiles({
      bucket: "gaston-dumps",
      items: [
        { key: "k/a.json", localPath: a },
        { key: "k/b.json", localPath: b },
      ],
      concurrency: 1,
      accountId: "acc",
      token: "tok",
      fetchImpl,
      retries: 0,
    });
    assert.equal(uploaded.length, 2);
    assert.ok(uploaded.every((u) => u.transport === "rest"));
    assert.ok(s3Puts >= 1);
    assert.equal(restPuts, 2);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test("r2PutFiles uploads in parallel and skips dry-run", async () => {
  clearR2S3CredentialCache();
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
    const fetchImpl = async (url, init) => {
      if (url.includes("/tokens/verify")) {
        return { ok: true, json: async () => ({ result: { id: "id1" } }) };
      }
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
  clearR2S3CredentialCache();
  const fetchImpl = async (url) => {
    if (url.includes("/tokens/verify")) {
      return { ok: true, json: async () => ({ result: { id: "id1" } }) };
    }
    return {
      ok: false,
      status: 404,
      text: async () => "",
      arrayBuffer: async () => new ArrayBuffer(0),
    };
  };
  const json = await r2GetJson({
    bucket: "gaston-dumps",
    key: "stations/fuel-fr/v1/manifest.json",
    accountId: "acc",
    token: "tok",
    fetchImpl,
  });
  assert.equal(json, null);
});
