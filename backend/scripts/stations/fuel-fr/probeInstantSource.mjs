/**
 * Cheap freshness probe for prix-carburants instantané ZIP.
 * HEAD for Last-Modified (no ETag on this origin), then optional download.
 */
import { existsSync, mkdirSync, writeFileSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { execFileSync } from "node:child_process";
import { INSTANTANE_URL } from "./priceRefreshPolicy.mjs";

/**
 * @param {{
 *   url?: string,
 *   fetchImpl?: typeof fetch,
 *   timeoutMs?: number,
 * }} [opts]
 * @returns {Promise<{ lastModified: string|null, contentLength: number|null, status: number }>}
 */
export async function headInstantane(opts = {}) {
  const url = opts.url || INSTANTANE_URL;
  const fetchImpl = opts.fetchImpl || fetch;
  const res = await fetchImpl(url, {
    method: "HEAD",
    headers: { "user-agent": "gaston-fuel-fr-tiles/1.0" },
    signal: AbortSignal.timeout(opts.timeoutMs ?? 30_000),
  });
  return {
    status: res.status,
    lastModified: res.headers.get("last-modified"),
    contentLength: Number(res.headers.get("content-length") || 0) || null,
    etag: res.headers.get("etag"),
  };
}

/**
 * Download + unzip instantané XML.
 * @returns {Promise<{ xml: string, lastModified: string|null, bytes: number }>}
 */
export async function downloadInstantaneXml(outDir, opts = {}) {
  const url = opts.url || INSTANTANE_URL;
  const fetchImpl = opts.fetchImpl || fetch;
  mkdirSync(outDir, { recursive: true });
  const res = await fetchImpl(url, {
    headers: { "user-agent": "gaston-fuel-fr-tiles/1.0" },
    signal: AbortSignal.timeout(opts.timeoutMs ?? 120_000),
  });
  if (!res.ok) throw new Error(`instantane download failed: ${res.status}`);
  const lastModified = res.headers.get("last-modified");
  const buf = Buffer.from(await res.arrayBuffer());
  const zipPath = join(outDir, "instant.zip");
  writeFileSync(zipPath, buf);
  execFileSync("unzip", ["-o", zipPath, "-d", outDir], { stdio: "pipe" });
  const xmlPath = join(outDir, "PrixCarburants_instantane.xml");
  if (!existsSync(xmlPath)) throw new Error("XML missing after unzip");
  return {
    xml: readFileSync(xmlPath, "latin1"),
    lastModified,
    bytes: buf.length,
  };
}
