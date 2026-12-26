/**
 * Proxy Worker GET /v1/admin/d1-quota (APP_API_KEY).
 * Access-gated site; any authenticated visitor can read quota.
 */
const API = "https://gaston-api.ludovic-valente.workers.dev";

export async function onRequestGet(context) {
  const token = context.env.GASTON_APP_API_KEY || context.env.APP_API_KEY;
  const base = (context.env.GASTON_API_BASE || API).replace(/\/$/, "");
  if (!token) {
    return Response.json(
      {
        ok: false,
        error: "app_api_key_missing",
        message:
          "Secret Pages GASTON_APP_API_KEY absent — impossible d’appeler le Worker pour le quota D1.",
      },
      { status: 503, headers: { "cache-control": "no-store" } },
    );
  }
  try {
    const res = await fetch(`${base}/v1/admin/d1-quota`, {
      headers: {
        Authorization: `Bearer ${token}`,
        Accept: "application/json",
        "User-Agent": "gaston-radar-admin",
      },
    });
    const text = await res.text();
    return new Response(text, {
      status: res.status,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "cache-control": "private, max-age=60",
      },
    });
  } catch (err) {
    return Response.json(
      {
        ok: false,
        error: "proxy_failed",
        message: String(err?.message || err),
      },
      { status: 502, headers: { "cache-control": "no-store" } },
    );
  }
}
