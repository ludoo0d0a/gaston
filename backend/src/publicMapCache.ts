/**
 * Edge Cache API for public radar-map / radar-roads responses.
 * Keys include dataset version so ingest / overrides invalidate without purging.
 *
 * D1 read cost (typical viewport ~15–30 geohash-5 cells):
 *   before: ~600–1500 row-reads / view (zones + overrides + approaches)
 *   after warm (ETag 304 or Cache API hit): 0 row-reads (version from memory)
 *   after cold miss: same as before, then cached
 */

import { cellsForBbox } from "./geohash";

const CACHE_NAME = "gaston-radar-tiles-v1";

export type CacheKind = "radar-map" | "radar-roads";

export function cellsKeyForBbox(
  minLat: number,
  maxLat: number,
  minLon: number,
  maxLon: number,
  precision = 5,
): string {
  const cells = cellsForBbox(minLat, maxLat, minLon, maxLon, precision)
    .slice(0, 80)
    .sort();
  // Use '+' — commas break If-None-Match list parsing.
  return cells.join("+");
}

export function buildEtag(
  version: string,
  kind: CacheKind,
  cellsKey: string,
  extra = "",
): string {
  // Weak validator — version bump changes identity.
  const raw = `${version}:${kind}:${cellsKey}:${extra}`;
  return `W/"${raw}"`;
}

export function etagMatches(
  ifNoneMatch: string | null,
  etag: string,
): boolean {
  if (!ifNoneMatch) return false;
  const strip = (s: string) => s.trim().replace(/^W\//, "").replaceAll('"', "");
  const wanted = strip(etag);
  // Exact match first (our ETags may contain commas in older keys).
  if (strip(ifNoneMatch) === wanted || ifNoneMatch.trim() === etag) return true;
  // RFC 9110 list — only split when the header clearly has multiple validators.
  return ifNoneMatch.split(/,(?=\s*W\/|\s*")/).some((part) => {
    const p = strip(part);
    return p === wanted || part.trim() === etag;
  });
}

export function cacheRequestKey(
  kind: CacheKind,
  version: string,
  cellsKey: string,
  extra = "",
): Request {
  const path = `/${kind}/v/${encodeURIComponent(version)}/c/${encodeURIComponent(cellsKey)}/x/${encodeURIComponent(extra)}`;
  return new Request(`https://cache.gaston.local${path}`, { method: "GET" });
}

export function notModifiedResponse(etag: string, version: string): Response {
  return new Response(null, {
    status: 304,
    headers: {
      etag,
      "x-gaston-dataset-version": version,
      "cache-control": "public, max-age=60, stale-while-revalidate=600",
    },
  });
}

export function withCacheHeaders(
  response: Response,
  etag: string,
  version: string,
  cacheState: "miss" | "hit" | "stored" | "stale",
): Response {
  const headers = new Headers(response.headers);
  headers.set("etag", etag);
  headers.set("x-gaston-dataset-version", version);
  headers.set("x-gaston-cache", cacheState);
  if (!headers.has("cache-control")) {
    headers.set(
      "cache-control",
      "public, max-age=60, stale-while-revalidate=600",
    );
  }
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

export async function matchTileCache(
  kind: CacheKind,
  version: string,
  cellsKey: string,
  extra = "",
): Promise<Response | null> {
  try {
    const cache = await caches.open(CACHE_NAME);
    const hit = await cache.match(
      cacheRequestKey(kind, version, cellsKey, extra),
    );
    if (!hit) return null;
    return withCacheHeaders(hit, hit.headers.get("etag") || "", version, "hit");
  } catch {
    return null;
  }
}

export async function putTileCache(
  kind: CacheKind,
  version: string,
  cellsKey: string,
  extra: string,
  response: Response,
  etag: string,
): Promise<void> {
  if (response.status !== 200) return;
  try {
    const cache = await caches.open(CACHE_NAME);
    const stored = withCacheHeaders(
      new Response(await response.clone().arrayBuffer(), {
        status: 200,
        headers: {
          "content-type":
            response.headers.get("content-type") ||
            "application/json; charset=utf-8",
        },
      }),
      etag,
      version,
      "stored",
    );
    await cache.put(cacheRequestKey(kind, version, cellsKey, extra), stored);
  } catch {
    /* Cache API unavailable in some tests */
  }
}

/** Last-good by full request URL (fallback when D1 throws / quota). */
export async function matchLastGoodByUrl(
  request: Request,
): Promise<Response | null> {
  try {
    const cache = await caches.open(CACHE_NAME);
    const url = new URL(request.url);
    const key = new Request(
      `https://cache.gaston.local/last-good${url.pathname}${url.search}`,
      { method: "GET" },
    );
    const hit = await cache.match(key);
    if (!hit) return null;
    const headers = new Headers(hit.headers);
    headers.set("x-gaston-cache", "stale");
    headers.set("cache-control", "private, no-store");
    return new Response(hit.body, { status: 200, headers });
  } catch {
    return null;
  }
}

export async function putLastGoodByUrl(
  request: Request,
  response: Response,
): Promise<void> {
  if (response.status !== 200) return;
  try {
    const cache = await caches.open(CACHE_NAME);
    const url = new URL(request.url);
    const key = new Request(
      `https://cache.gaston.local/last-good${url.pathname}${url.search}`,
      { method: "GET" },
    );
    await cache.put(
      key,
      new Response(await response.clone().arrayBuffer(), {
        status: 200,
        headers: {
          "content-type":
            response.headers.get("content-type") ||
            "application/json; charset=utf-8",
          "cache-control": "public, max-age=86400",
          "x-gaston-cache": "stored",
        },
      }),
    );
  } catch {
    /* ignore */
  }
}
