/**
 * Direct Cloudflare R2 HTTP API helpers (parallel PUT/GET).
 * Auth: CLOUDFLARE_API_TOKEN (CI sets this from CLOUDFLARE_RADAR_API_TOKEN)
 *       + CLOUDFLARE_ACCOUNT_ID — no new secrets.
 *
 * Endpoint (account API):
 *   https://api.cloudflare.com/client/v4/accounts/{account}/r2/buckets/{bucket}/objects/{key}
 */
import { readFileSync, writeFileSync, mkdirSync, existsSync } from "node:fs";
import { dirname } from "node:path";

export const DEFAULT_R2_CONCURRENCY = 20;
export const DEFAULT_R2_RETRIES = 3;

function envCreds() {
  const accountId = process.env.CLOUDFLARE_ACCOUNT_ID || "";
  const token =
    process.env.CLOUDFLARE_API_TOKEN ||
    process.env.CLOUDFLARE_RADAR_API_TOKEN ||
    "";
  return { accountId, token };
}

export function r2ObjectUrl(accountId, bucket, key) {
  return `https://api.cloudflare.com/client/v4/accounts/${accountId}/r2/buckets/${encodeURIComponent(bucket)}/objects/${encodeURIComponent(key)}`;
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
 * }} opts
 */
export async function r2PutObject(opts) {
  const env = envCreds();
  const accountId = opts.accountId || env.accountId;
  const token = opts.token || env.token;
  if (!accountId || !token) {
    throw new Error(
      "R2 PUT needs CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_API_TOKEN (or CLOUDFLARE_RADAR_API_TOKEN)",
    );
  }
  const fetchImpl = opts.fetchImpl || fetch;
  const retries = opts.retries ?? DEFAULT_R2_RETRIES;
  const url = r2ObjectUrl(accountId, opts.bucket, opts.key);
  const body =
    typeof opts.body === "string" ? Buffer.from(opts.body, "utf8") : opts.body;
  let lastErr = null;
  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      const res = await fetchImpl(url, {
        method: "PUT",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type":
            opts.contentType || "application/json; charset=utf-8",
        },
        body,
      });
      if (res.ok) return { key: opts.key, status: res.status };
      const text = await res.text().catch(() => "");
      lastErr = new Error(
        `R2 PUT ${opts.key} → ${res.status}: ${text.slice(0, 400)}`,
      );
      if (res.status === 429 || res.status >= 500) {
        await sleep(250 * 2 ** attempt);
        continue;
      }
      throw lastErr;
    } catch (e) {
      lastErr = e instanceof Error ? e : new Error(String(e));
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
 * }} opts
 * @returns {Promise<Buffer|null>}
 */
export async function r2GetObject(opts) {
  const env = envCreds();
  const accountId = opts.accountId || env.accountId;
  const token = opts.token || env.token;
  if (!accountId || !token) return null;
  const fetchImpl = opts.fetchImpl || fetch;
  const url = r2ObjectUrl(accountId, opts.bucket, opts.key);
  try {
    const res = await fetchImpl(url, {
      method: "GET",
      headers: { Authorization: `Bearer ${token}` },
    });
    if (res.status === 404) return null;
    if (!res.ok) return null;
    const ab = await res.arrayBuffer();
    return Buffer.from(ab);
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
 * @param {{
 *   bucket: string,
 *   items: Array<{ key: string, localPath: string, contentType?: string }>,
 *   concurrency?: number,
 *   dryRun?: boolean,
 *   fetchImpl?: typeof fetch,
 *   accountId?: string,
 *   token?: string,
 *   onProgress?: (p: { done: number, total: number, key: string }) => void,
 * }} opts
 */
export async function r2PutFiles(opts) {
  const items = opts.items || [];
  const concurrency = opts.concurrency ?? DEFAULT_R2_CONCURRENCY;
  if (opts.dryRun) {
    return items.map((it) => ({ key: it.key, dry_run: true }));
  }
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
    });
    done += 1;
    opts.onProgress?.({ done, total: items.length, key: it.key });
    return result;
  });
}

/** Convenience: write bytes to a temp path then PUT (kept for callers that need a path). */
export function ensureParentDir(filePath) {
  mkdirSync(dirname(filePath), { recursive: true });
}

export function writeJsonFile(filePath, value) {
  ensureParentDir(filePath);
  writeFileSync(filePath, JSON.stringify(value, null, 2), "utf8");
  return filePath;
}
