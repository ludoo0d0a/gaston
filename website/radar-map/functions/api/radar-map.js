/**
 * Same-origin proxy → Worker GET /v1/public/radar-map.
 *
 * Prefer service binding GASTON_API (no public workers.dev hop). Forward
 * Cloudflare Access JWT so the Worker can validate web access. Optional
 * WEB_MAP_API_KEY (Pages secret) as Bearer fallback for local / tooling.
 *
 * Pages env:
 *   GASTON_API        service binding → gaston-api Worker
 *   GASTON_API_BASE   fallback URL (default workers.dev)
 *   WEB_MAP_API_KEY   optional Bearer when Access JWT is absent
 */
import { extractAccessJwt } from "../_shared/workerAdmin.js";

const DEFAULT_API_BASE = "https://gaston-api.ludovic-valente.workers.dev";

export async function onRequestGet(context) {
  const reqUrl = new URL(context.request.url);
  const path = "/v1/public/radar-map";
  const qs = reqUrl.searchParams.toString();
  const pathWithQuery = qs ? `${path}?${qs}` : path;

  const headers = { Accept: "application/json" };
  const jwt = extractAccessJwt(context.request);
  if (jwt) {
    headers["Cf-Access-Jwt-Assertion"] = jwt;
  }
  const clientAuth = context.request.headers.get("Authorization");
  if (clientAuth) {
    headers.Authorization = clientAuth;
  } else if (context.env.WEB_MAP_API_KEY) {
    headers.Authorization = `Bearer ${context.env.WEB_MAP_API_KEY}`;
  }

  /** @type {Response} */
  let upstreamRes;
  if (
    context.env.GASTON_API &&
    typeof context.env.GASTON_API.fetch === "function"
  ) {
    const url = new URL(pathWithQuery, "https://gaston-api.internal");
    upstreamRes = await context.env.GASTON_API.fetch(
      new Request(url.toString(), { headers }),
    );
  } else {
    const base = (
      context.env.GASTON_API_BASE || DEFAULT_API_BASE
    ).replace(/\/$/, "");
    upstreamRes = await fetch(`${base}${pathWithQuery}`, { headers });
  }

  // Read once — never return the upstream Response body for the client to
  // re-parse after we already consumed it. Plain-text CF 1101 becomes JSON.
  const text = await upstreamRes.text();
  const out = new Headers();
  const contentType = upstreamRes.headers.get("content-type") || "";
  const retryAfter = upstreamRes.headers.get("retry-after");
  if (retryAfter) out.set("retry-after", retryAfter);
  const etag = upstreamRes.headers.get("etag");
  if (etag) out.set("etag", etag);
  out.set("cache-control", "private, no-store");

  const looksJson =
    contentType.includes("json") ||
    (text.length > 0 && (text[0] === "{" || text[0] === "["));
  if (looksJson || upstreamRes.status === 304) {
    if (contentType) out.set("content-type", contentType);
    else if (upstreamRes.status !== 304) {
      out.set("content-type", "application/json; charset=utf-8");
    }
    return new Response(upstreamRes.status === 304 ? null : text, {
      status: upstreamRes.status,
      headers: out,
    });
  }

  out.set("content-type", "application/json; charset=utf-8");
  const isQuota = /7500|row read|D1/i.test(text);
  const payload = {
    error: {
      code: isQuota ? "d1_quota_exceeded" : "upstream_error",
      message: isQuota
        ? "Quota D1 gratuit atteint — données de retour à 01:00 (Paris)"
        : text.slice(0, 400) || `HTTP ${upstreamRes.status}`,
    },
    code: isQuota ? "d1_quota_exceeded" : "upstream_error",
    message: text.slice(0, 400),
  };
  return new Response(JSON.stringify(payload), {
    status: upstreamRes.status >= 500 ? 503 : upstreamRes.status || 502,
    headers: out,
  });
}

export async function onRequestOptions() {
  return new Response(null, {
    status: 204,
    headers: {
      "access-control-allow-methods": "GET, OPTIONS",
      "access-control-allow-headers":
        "Authorization, Content-Type, Cf-Access-Jwt-Assertion",
      "access-control-max-age": "86400",
    },
  });
}
