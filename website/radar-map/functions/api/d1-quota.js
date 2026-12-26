/**
 * Proxy Worker GET /v1/admin/d1-quota via Cloudflare Access JWT.
 */
import { workerAdmin } from "../_shared/workerAdmin.js";

export async function onRequestGet(context) {
  const data = await workerAdmin(
    context.env,
    context.request,
    "GET",
    "/v1/admin/d1-quota",
  );
  const status = data.ok ? 200 : data.status || 502;
  return Response.json(data, {
    status,
    headers: {
      "cache-control": data.ok ? "private, max-age=60" : "no-store",
    },
  });
}
