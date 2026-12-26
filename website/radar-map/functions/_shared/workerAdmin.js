/**
 * Pages → Worker admin calls authenticated by Cloudflare Access JWT
 * (forwarded Cf-Access-Jwt-Assertion). Prefer service binding GASTON_API
 * (no public workers.dev hop); fall back to GASTON_API_BASE / workers.dev.
 */
const API = "https://gaston-api.ludovic-valente.workers.dev";

export function accessEmail(request) {
  return (
    request.headers.get("Cf-Access-Authenticated-User-Email") || ""
  ).toLowerCase();
}

export function extractAccessJwt(request) {
  const header = request.headers.get("Cf-Access-Jwt-Assertion");
  if (header?.trim()) return header.trim();
  const cookie = request.headers.get("Cookie") || "";
  const m = /(?:^|;\s*)CF_Authorization=([^;]+)/i.exec(cookie);
  if (!m?.[1]) return null;
  try {
    return decodeURIComponent(m[1].trim());
  } catch {
    return m[1].trim();
  }
}

/**
 * @param {any} env
 * @param {Request} incomingRequest
 * @param {string} method
 * @param {string} path
 * @param {unknown} [body]
 */
export async function workerAdmin(env, incomingRequest, method, path, body) {
  try {
    const jwt = extractAccessJwt(incomingRequest);
    if (!jwt) {
      return {
        ok: false,
        status: 401,
        error: "access_jwt_missing",
        message:
          "Jeton Cloudflare Access manquant — reconnectez-vous à Access puis réessayez.",
      };
    }

    const headers = {
      "Cf-Access-Jwt-Assertion": jwt,
      Accept: "application/json",
      "Content-Type": "application/json",
      "User-Agent": "gaston-radar-admin",
    };
    const init = {
      method,
      headers,
      body: body == null ? undefined : JSON.stringify(body),
    };

    /** @type {Response} */
    let res;
    if (env.GASTON_API && typeof env.GASTON_API.fetch === "function") {
      // Service binding — stays on the edge, bypasses Access on workers.dev.
      const url = new URL(path, "https://gaston-api.internal");
      res = await env.GASTON_API.fetch(new Request(url.toString(), init));
    } else {
      const base = (env.GASTON_API_BASE || API).replace(/\/$/, "");
      res = await fetch(`${base}${path}`, {
        ...init,
        signal: AbortSignal.timeout(15_000),
      });
    }

    const text = await res.text();
    let data = {};
    try {
      data = text ? JSON.parse(text) : {};
    } catch {
      const snippet = text.slice(0, 400);
      const isHtml = /^\s*</.test(snippet);
      data = {
        error: "upstream_non_json",
        message: isHtml
          ? `Worker a renvoyé du HTML (HTTP ${res.status}) — binding/URL Access ?`
          : snippet || `HTTP ${res.status} (corps non JSON)`,
        raw: isHtml ? undefined : snippet,
      };
    }
    if (data && typeof data === "object" && data.message == null) {
      if (typeof data.error === "string") data.message = data.error;
      else if (data.error && typeof data.error.message === "string") {
        data.message = data.error.message;
      } else if (typeof data.raw === "string") {
        data.message = data.raw;
      }
    }
    return {
      ok: res.ok && data.ok !== false,
      status: res.status,
      via: env.GASTON_API ? "service_binding" : "fetch",
      ...data,
    };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    return {
      ok: false,
      status: 502,
      error: "worker_fetch_failed",
      message: `Appel Worker échoué: ${msg.slice(0, 200)}`,
    };
  }
}
