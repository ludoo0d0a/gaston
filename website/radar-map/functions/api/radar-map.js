/**
 * Same-origin proxy → Worker GET /v1/public/radar-map.
 * Keeps WEB_MAP_API_KEY out of the browser when set as a Pages secret.
 *
 * Pages env (optional):
 *   GASTON_API_BASE   default https://gaston-api.ludovic-valente.workers.dev
 *   WEB_MAP_API_KEY   forwarded as Bearer when the client does not send Authorization
 */
const DEFAULT_API_BASE = "https://gaston-api.ludovic-valente.workers.dev";

export async function onRequestGet(context) {
  const reqUrl = new URL(context.request.url);
  const base = (
    context.env.GASTON_API_BASE || DEFAULT_API_BASE
  ).replace(/\/$/, "");
  const upstream = new URL(`${base}/v1/public/radar-map`);
  for (const [key, value] of reqUrl.searchParams) {
    upstream.searchParams.set(key, value);
  }

  const headers = { Accept: "application/json" };
  const clientAuth = context.request.headers.get("Authorization");
  if (clientAuth) {
    headers.Authorization = clientAuth;
  } else if (context.env.WEB_MAP_API_KEY) {
    headers.Authorization = `Bearer ${context.env.WEB_MAP_API_KEY}`;
  }

  const upstreamRes = await fetch(upstream.toString(), { headers });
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
      "access-control-allow-headers": "Authorization, Content-Type",
      "access-control-max-age": "86400",
    },
  });
}
