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
  const body = await upstreamRes.arrayBuffer();
  const out = new Headers();
  const contentType = upstreamRes.headers.get("content-type");
  if (contentType) out.set("content-type", contentType);
  // Viewport queries change often; avoid sticky empty/partial caches on phones.
  out.set("cache-control", "private, no-store");
  return new Response(body, { status: upstreamRes.status, headers: out });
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
