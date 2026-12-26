/**
 * Proxy Worker GET /v1/admin/d1-quota via Cloudflare Access JWT.
 * Always returns JSON — never HTML. Avoid HTTP 502 status (CF edge may
 * replace Function 502 bodies with an HTML error page).
 */
import { workerAdmin } from "../_shared/workerAdmin.js";

export async function onRequestGet(context) {
  try {
    const data = await workerAdmin(
      context.env,
      context.request,
      "GET",
      "/v1/admin/d1-quota",
    );

    if (data.ok) {
      return Response.json(data, {
        status: 200,
        headers: { "cache-control": "private, max-age=60" },
      });
    }

    // Preserve auth / misconfig statuses; map other failures to 200 + ok:false
    // so the admin UI always receives parseable JSON (not CF HTML 502).
    const upstream = Number(data.status) || 0;
    const status =
      upstream === 401 || upstream === 403 || upstream === 503 ? upstream : 200;

    return Response.json(
      {
        ok: false,
        error: data.error || "quota_unavailable",
        message:
          data.message ||
          `Quota indisponible (upstream HTTP ${upstream || "?"})`,
        status: upstream || undefined,
        via: data.via,
      },
      {
        status,
        headers: { "cache-control": "no-store" },
      },
    );
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    return Response.json(
      {
        ok: false,
        error: "proxy_failed",
        message: `Proxy /api/d1-quota: ${msg.slice(0, 200)}`,
      },
      {
        status: 200,
        headers: { "cache-control": "no-store" },
      },
    );
  }
}
