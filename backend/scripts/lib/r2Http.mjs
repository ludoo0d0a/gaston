/**
 * R2 object PUT/GET for Gaston tile publishers.
 *
 * Preferred path: S3-compatible API
 *   https://${ACCOUNT_ID}.r2.cloudflarestorage.com
 *   SigV4 region=auto
 *   Access Key ID = token id from /user/tokens/verify (or accounts/{id}/tokens/verify)
 *   Secret Access Key = SHA-256 hex of CLOUDFLARE_API_TOKEN value
 *   Zero new secrets — reuses CLOUDFLARE_RADAR_API_TOKEN + CLOUDFLARE_ACCOUNT_ID.
 *
 * Fallback: Cloudflare REST API with a 1,200 req / 5 min rate limiter
 *   (slashes in object keys MUST stay as `/`, never `%2F`).
 */
import { createHash, createHmac } from "node:crypto";
import { readFileSync, writeFileSync, mkdirSync, existsSync } from "node:fs";
import { dirname } from "node:path";

export const DEFAULT_R2_CONCURRENCY = 20;
export const DEFAULT_R2_RETRIES = 3;
/** Leave headroom under Cloudflare's 1,200 REST requests / 5 minutes. */
export const REST_RATE_LIMIT = 1100;
export const REST_RATE_WINDOW_MS = 5 * 60 * 1000;

function envCreds() {
  const accountId = process.env.CLOUDFLARE_ACCOUNT_ID || "";
  const token =
    process.env.CLOUDFLARE_API_TOKEN ||
    process.env.CLOUDFLARE_RADAR_API_TOKEN ||
    "";
  return { accountId, token };
}

/**
 * Encode an R2 object key for the Cloudflare REST API path.
 * Slashes must remain literal `/` — encode each path segment separately.
 * @see https://developers.cloudflare.com/r2/reference/cli-commands/
 */
export function encodeR2ObjectKey(key) {
  return String(key)
    .split("/")
    .map((segment) => encodeURIComponent(segment))
    .join("/");
}

export function r2ObjectUrl(accountId, bucket, key) {
  return `https://api.cloudflare.com/client/v4/accounts/${accountId}/r2/buckets/${encodeURIComponent(bucket)}/objects/${encodeR2ObjectKey(key)}`;
}

export function r2S3ObjectUrl(accountId, bucket, key) {
  // Path-style: host/bucket/key — encode each key segment, keep `/` separators.
  return `https://${accountId}.r2.cloudflarestorage.com/${encodeURIComponent(bucket)}/${encodeR2ObjectKey(key)}`;
}

/**
 * Run async tasks with a fixed concurrency pool.
 * @template T
 * @param {T[]} items
 * @param {number} concurrency
 * @param {(item: T, index: number) => Promise<unknown>} worker
 */
export async function mapPool(items, concurrency, worker) {
  const n = Math.max(1, Math.min(concurrency, items.length || 1));
  let next = 0;
  const results = new Array(items.length);
  async function run() {
    while (next < items.length) {
      const i = next++;
      results[i] = await worker(items[i], i);
    }
  }
  await Promise.all(Array.from({ length: Math.min(n, items.length) }, () => run()));
  return results;
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

function sha256Hex(data) {
  return createHash("sha256").update(data).digest("hex");
}

function hmac(key, data) {
  return createHmac("sha256", key).update(data).digest();
}

function hmacHex(key, data) {
  return createHmac("sha256", key).update(data).digest("hex");
}

/** Sliding-window rate limiter for REST API fallback. */
export class SlidingWindowRateLimiter {
  /**
   * @param {{ max?: number, windowMs?: number, now?: () => number, sleepFn?: (ms:number)=>Promise<void> }} [opts]
   */
  constructor(opts = {}) {
    this.max = opts.max ?? REST_RATE_LIMIT;
    this.windowMs = opts.windowMs ?? REST_RATE_WINDOW_MS;
    this.now = opts.now || (() => Date.now());
    this.sleepFn = opts.sleepFn || sleep;
    /** @type {number[]} */
    this.timestamps = [];
    this._chain = Promise.resolve();
  }

  async acquire() {
    // Serialize acquires so concurrent callers don't overshoot the window.
    const run = this._chain.then(() => this._acquire());
    this._chain = run.catch(() => {});
    return run;
  }

  async _acquire() {
    for (;;) {
      const now = this.now();
      this.timestamps = this.timestamps.filter((t) => now - t < this.windowMs);
      if (this.timestamps.length < this.max) {
        this.timestamps.push(now);
        return;
      }
      const waitMs = this.windowMs - (now - this.timestamps[0]) + 5;
      await this.sleepFn(Math.max(waitMs, 50));
    }
  }
}

let sharedRestLimiter = null;
function getRestLimiter() {
  if (!sharedRestLimiter) sharedRestLimiter = new SlidingWindowRateLimiter();
  return sharedRestLimiter;
}

/** @type {{ accessKeyId: string, secretAccessKey: string, accountId: string } | null | undefined} */
let cachedS3Creds;
/** @type {string|null|undefined} */
let cachedS3CredsToken;

/**
 * Derive R2 S3 credentials from the Cloudflare API token.
 * Access Key ID = token id from verify; Secret = SHA-256 hex of token value.
 * @returns {Promise<{ accessKeyId: string, secretAccessKey: string, accountId: string }|null>}
 */
export async function deriveR2S3Credentials(opts = {}) {
  const env = envCreds();
  const accountId = opts.accountId || env.accountId;
  const token = opts.token || env.token;
  const fetchImpl = opts.fetchImpl || fetch;
  if (!accountId || !token) return null;

  if (cachedS3Creds && cachedS3CredsToken === token && cachedS3Creds.accountId === accountId) {
    return cachedS3Creds;
  }

  const secretAccessKey = sha256Hex(token);
  const endpoints = [
    "https://api.cloudflare.com/client/v4/user/tokens/verify",
    `https://api.cloudflare.com/client/v4/accounts/${accountId}/tokens/verify`,
  ];

  for (const url of endpoints) {
    try {
      const res = await fetchImpl(url, {
        headers: {
          Authorization: `Bearer ${token}`,
          "user-agent": "gaston-r2-s3/1.0",
        },
        signal: AbortSignal.timeout(opts.timeoutMs ?? 15_000),
      });
      if (!res.ok) continue;
      const json = await res.json();
      const id = json?.result?.id;
      if (typeof id === "string" && id.length > 0) {
        cachedS3Creds = { accessKeyId: id, secretAccessKey, accountId };
        cachedS3CredsToken = token;
        return cachedS3Creds;
      }
    } catch {
      /* try next */
    }
  }
  cachedS3Creds = null;
  cachedS3CredsToken = token;
  return null;
}

/** Reset cached S3 creds (tests). */
export function clearR2S3CredentialCache() {
  cachedS3Creds = undefined;
  cachedS3CredsToken = undefined;
  sharedRestLimiter = null;
}

/**
 * AWS SigV4 Authorization header for a single R2 S3 request.
 */
export function signS3Request(opts) {
  const {
    method,
    url,
    accessKeyId,
    secretAccessKey,
    body,
    contentType,
    amzDate: amzDateOpt,
  } = opts;
  const parsed = new URL(url);
  const amzDate =
    amzDateOpt ||
    new Date()
      .toISOString()
      .replace(/[-:]/g, "")
      .replace(/\.\d{3}Z$/, "Z");
  const dateStamp = amzDate.slice(0, 8);
  const region = "auto";
  const service = "s3";
  const payloadHash = sha256Hex(body || "");

  const headers = {
    host: parsed.host,
    "x-amz-content-sha256": payloadHash,
    "x-amz-date": amzDate,
  };
  if (contentType) headers["content-type"] = contentType;

  const signedHeaderKeys = Object.keys(headers).sort();
  const canonicalHeaders = signedHeaderKeys
    .map((k) => `${k}:${headers[k]}\n`)
    .join("");
  const signedHeaders = signedHeaderKeys.join(";");
  const canonicalUri = parsed.pathname
    .split("/")
    .map((seg) => encodeURIComponent(decodeURIComponent(seg)))
    .join("/");
  const canonicalQuery = [...parsed.searchParams.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(v)}`)
    .join("&");

  const canonicalRequest = [
    method,
    canonicalUri,
    canonicalQuery,
    canonicalHeaders,
    signedHeaders,
    payloadHash,
  ].join("\n");

  const credentialScope = `${dateStamp}/${region}/${service}/aws4_request`;
  const stringToSign = [
    "AWS4-HMAC-SHA256",
    amzDate,
    credentialScope,
    sha256Hex(canonicalRequest),
  ].join("\n");

  const kDate = hmac(`AWS4${secretAccessKey}`, dateStamp);
  const kRegion = hmac(kDate, region);
  const kService = hmac(kRegion, service);
  const kSigning = hmac(kService, "aws4_request");
  const signature = hmacHex(kSigning, stringToSign);

  headers.authorization = `AWS4-HMAC-SHA256 Credential=${accessKeyId}/${credentialScope}, SignedHeaders=${signedHeaders}, Signature=${signature}`;
  return { headers, amzDate, payloadHash };
}

/** HTTP statuses that are safe / useful to retry. */
function isRetryableStatusMessage(msg) {
  return (
    msg.includes(" → 429") ||
    msg.includes(" → 500") ||
    msg.includes(" → 502") ||
    msg.includes(" → 503") ||
    msg.includes(" → 504")
  );
}

/**
 * S3 auth / client failures that should fall back to Cloudflare REST instead of
 * failing the whole tile upload (token verify can succeed while SigV4 is rejected).
 */
function isS3NonRetryableFallbackMessage(msg) {
  if (isRetryableStatusMessage(msg)) return false;
  return (
    / → (400|401|403|405|404)\b/.test(msg) ||
    /AccessDenied|InvalidAccessKey|SignatureDoesNotMatch|InvalidArgument|Unauthorized/i.test(
      msg,
    )
  );
}

function switchTransportToRest(transport, reason) {
  if (!transport || transport.mode === "rest") return;
  console.warn(
    `[r2] S3 rejected (${reason}) — falling back to Cloudflare REST API with 1,200 req/5min rate limiter`,
  );
  transport.mode = "rest";
}

async function s3PutObject(opts, creds) {
  const fetchImpl = opts.fetchImpl || fetch;
  const body =
    typeof opts.body === "string" ? Buffer.from(opts.body, "utf8") : opts.body;
  const contentType = opts.contentType || "application/json; charset=utf-8";
  const url = r2S3ObjectUrl(creds.accountId, opts.bucket, opts.key);
  const signed = signS3Request({
    method: "PUT",
    url,
    accessKeyId: creds.accessKeyId,
    secretAccessKey: creds.secretAccessKey,
    body,
    contentType,
  });
  const res = await fetchImpl(url, {
    method: "PUT",
    headers: {
      ...signed.headers,
      "content-type": contentType,
    },
    body,
  });
  if (!res.ok) {
    const text = await res.text().catch(() => "");
    throw new Error(`R2 S3 PUT ${opts.key} → ${res.status}: ${text.slice(0, 400)}`);
  }
  return { key: opts.key, status: res.status, transport: "s3" };
}

async function s3GetObject(opts, creds) {
  const fetchImpl = opts.fetchImpl || fetch;
  const url = r2S3ObjectUrl(creds.accountId, opts.bucket, opts.key);
  const signed = signS3Request({
    method: "GET",
    url,
    accessKeyId: creds.accessKeyId,
    secretAccessKey: creds.secretAccessKey,
    body: "",
  });
  const res = await fetchImpl(url, {
    method: "GET",
    headers: signed.headers,
  });
  if (res.status === 404) return null;
  if (!res.ok) {
    const text = await res.text().catch(() => "");
    throw new Error(`R2 S3 GET ${opts.key} → ${res.status}: ${text.slice(0, 400)}`);
  }
  return Buffer.from(await res.arrayBuffer());
}

async function restPutObject(opts, accountId, token) {
  const fetchImpl = opts.fetchImpl || fetch;
  const limiter = opts.rateLimiter || getRestLimiter();
  await limiter.acquire();
  const body =
    typeof opts.body === "string" ? Buffer.from(opts.body, "utf8") : opts.body;
  const url = r2ObjectUrl(accountId, opts.bucket, opts.key);
  const res = await fetchImpl(url, {
    method: "PUT",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": opts.contentType || "application/json; charset=utf-8",
    },
    body,
  });
  if (!res.ok) {
    const text = await res.text().catch(() => "");
    throw new Error(`R2 REST PUT ${opts.key} → ${res.status}: ${text.slice(0, 400)}`);
  }
  return { key: opts.key, status: res.status, transport: "rest" };
}

async function restGetObject(opts, accountId, token) {
  const fetchImpl = opts.fetchImpl || fetch;
  const limiter = opts.rateLimiter || getRestLimiter();
  await limiter.acquire();
  const url = r2ObjectUrl(accountId, opts.bucket, opts.key);
  const res = await fetchImpl(url, {
    method: "GET",
    headers: { Authorization: `Bearer ${token}` },
  });
  if (res.status === 404) return null;
  if (!res.ok) return null;
  return Buffer.from(await res.arrayBuffer());
}

/**
 * Resolve transport: prefer S3; fall back to rate-limited REST.
 * @returns {Promise<{ mode: "s3"|"rest", creds?: object, accountId: string, token: string }>}
 */
export async function resolveR2Transport(opts = {}) {
  const env = envCreds();
  const accountId = opts.accountId || env.accountId;
  const token = opts.token || env.token;
  if (!accountId || !token) {
    throw new Error(
      "R2 needs CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_API_TOKEN (or CLOUDFLARE_RADAR_API_TOKEN)",
    );
  }
  if (opts.forceRest) {
    console.warn(
      "[r2] using Cloudflare REST API (forced) with 1,200 req/5min rate limiter",
    );
    return { mode: "rest", accountId, token };
  }
  if (opts.s3Creds) {
    return { mode: "s3", creds: opts.s3Creds, accountId, token };
  }
  const creds = await deriveR2S3Credentials({
    accountId,
    token,
    fetchImpl: opts.fetchImpl,
  });
  if (creds) {
    return { mode: "s3", creds, accountId, token };
  }
  console.warn(
    "[r2] token verify / S3 credential derivation failed — falling back to Cloudflare REST API with 1,200 req/5min rate limiter (slow for large tile sets)",
  );
  return { mode: "rest", accountId, token };
}

/**
 * @param {{
 *   bucket: string,
 *   key: string,
 *   body: Buffer|Uint8Array|string,
 *   contentType?: string,
 *   accountId?: string,
 *   token?: string,
 *   fetchImpl?: typeof fetch,
 *   retries?: number,
 *   forceRest?: boolean,
 *   s3Creds?: object,
 *   rateLimiter?: SlidingWindowRateLimiter,
 *   transport?: { mode: string, creds?: object, accountId: string, token: string },
 * }} opts
 */
export async function r2PutObject(opts) {
  const retries = opts.retries ?? DEFAULT_R2_RETRIES;
  const transport =
    opts.transport ||
    (await resolveR2Transport({
      accountId: opts.accountId,
      token: opts.token,
      fetchImpl: opts.fetchImpl,
      forceRest: opts.forceRest,
      s3Creds: opts.s3Creds,
    }));

  let lastErr = null;
  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      if (transport.mode === "s3") {
        return await s3PutObject(opts, transport.creds);
      }
      return await restPutObject(opts, transport.accountId, transport.token);
    } catch (e) {
      lastErr = e instanceof Error ? e : new Error(String(e));
      const msg = lastErr.message || "";

      // Token verify can succeed while S3 SigV4 is rejected — fall back to REST.
      if (
        transport.mode === "s3" &&
        isS3NonRetryableFallbackMessage(msg)
      ) {
        switchTransportToRest(transport, msg.slice(0, 120));
        try {
          return await restPutObject(
            opts,
            transport.accountId,
            transport.token,
          );
        } catch (restErr) {
          lastErr =
            restErr instanceof Error ? restErr : new Error(String(restErr));
          break;
        }
      }

      const retryable = isRetryableStatusMessage(msg);
      if (attempt < retries && retryable) {
        await sleep(250 * 2 ** attempt);
        continue;
      }
      if (attempt < retries) {
        await sleep(250 * 2 ** attempt);
        continue;
      }
    }
  }
  throw lastErr || new Error(`R2 PUT failed ${opts.key}`);
}

/**
 * @param {{
 *   bucket: string,
 *   key: string,
 *   accountId?: string,
 *   token?: string,
 *   fetchImpl?: typeof fetch,
 *   forceRest?: boolean,
 *   s3Creds?: object,
 *   rateLimiter?: SlidingWindowRateLimiter,
 *   transport?: { mode: string, creds?: object, accountId: string, token: string },
 * }} opts
 * @returns {Promise<Buffer|null>}
 */
export async function r2GetObject(opts) {
  try {
    const transport =
      opts.transport ||
      (await resolveR2Transport({
        accountId: opts.accountId,
        token: opts.token,
        fetchImpl: opts.fetchImpl,
        forceRest: opts.forceRest,
        s3Creds: opts.s3Creds,
      }));
    if (transport.mode === "s3") {
      try {
        return await s3GetObject(opts, transport.creds);
      } catch (e) {
        const msg = e instanceof Error ? e.message : String(e);
        if (isS3NonRetryableFallbackMessage(msg)) {
          switchTransportToRest(transport, msg.slice(0, 120));
          return await restGetObject(
            opts,
            transport.accountId,
            transport.token,
          );
        }
        throw e;
      }
    }
    return await restGetObject(opts, transport.accountId, transport.token);
  } catch {
    return null;
  }
}

export async function r2GetJson(opts) {
  const buf = await r2GetObject(opts);
  if (!buf) return null;
  try {
    return JSON.parse(buf.toString("utf8"));
  } catch {
    return null;
  }
}

/**
 * Upload many local files with bounded concurrency + retries.
 * Resolves transport once, then reuses it for all PUTs.
 */
export async function r2PutFiles(opts) {
  const items = opts.items || [];
  const concurrency = opts.concurrency ?? DEFAULT_R2_CONCURRENCY;
  if (opts.dryRun) {
    return items.map((it) => ({ key: it.key, dry_run: true }));
  }

  const transport = await resolveR2Transport({
    accountId: opts.accountId,
    token: opts.token,
    fetchImpl: opts.fetchImpl,
    forceRest: opts.forceRest,
    s3Creds: opts.s3Creds,
  });
  console.log(
    `[r2] upload transport=${transport.mode} files=${items.length} concurrency=${concurrency}`,
  );

  let done = 0;
  return mapPool(items, concurrency, async (it) => {
    if (!existsSync(it.localPath)) {
      throw new Error(`Missing local file for R2 key ${it.key}: ${it.localPath}`);
    }
    const body = readFileSync(it.localPath);
    const result = await r2PutObject({
      bucket: opts.bucket,
      key: it.key,
      body,
      contentType: it.contentType,
      fetchImpl: opts.fetchImpl,
      accountId: opts.accountId,
      token: opts.token,
      transport,
      rateLimiter: opts.rateLimiter,
      retries: opts.retries,
    });
    done += 1;
    opts.onProgress?.({ done, total: items.length, key: it.key });
    return result;
  });
}

export function ensureParentDir(filePath) {
  mkdirSync(dirname(filePath), { recursive: true });
}

export function writeJsonFile(filePath, value) {
  ensureParentDir(filePath);
  writeFileSync(filePath, JSON.stringify(value, null, 2), "utf8");
  return filePath;
}
