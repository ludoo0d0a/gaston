/**
 * Pages → Worker admin calls authenticated by Cloudflare Access JWT
 * (forwarded Cf-Access-Jwt-Assertion). No shared APP_API_KEY.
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

export async function workerAdmin(env, incomingRequest, method, path, body) {
  const base = (env.GASTON_API_BASE || API).replace(/\/$/, "");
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
  const res = await fetch(`${base}${path}`, {
    method,
    headers: {
      "Cf-Access-Jwt-Assertion": jwt,
      Accept: "application/json",
      "Content-Type": "application/json",
      "User-Agent": "gaston-radar-admin",
    },
    body: body == null ? undefined : JSON.stringify(body),
  });
  // Read body once — never res.json() then res.text() on the same Response.
  const text = await res.text();
  let data = {};
  try {
    data = text ? JSON.parse(text) : {};
  } catch {
    data = { raw: text.slice(0, 400), message: text.slice(0, 400) };
  }
  if (data && typeof data === "object" && data.message == null) {
    if (typeof data.error === "string") data.message = data.error;
    else if (data.error && typeof data.error.message === "string") {
      data.message = data.error.message;
    } else if (typeof data.raw === "string") {
      data.message = data.raw;
    }
  }
  return { ok: res.ok, status: res.status, ...data };
}
