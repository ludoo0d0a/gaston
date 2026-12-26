/**
 * Cloudflare Access JWT gate for /v1/admin/* (Pages → Worker).
 * Validates Cf-Access-Jwt-Assertion (or CF_Authorization cookie) against
 * https://<team>.cloudflareaccess.com/cdn-cgi/access/certs and checks AUD + admin email.
 */
import { createRemoteJWKSet, jwtVerify, type JWTPayload } from "jose";

export const ACCESS_ADMIN_EMAIL = "ludovic.valente@gmail.com";
export const DEFAULT_ACCESS_TEAM_DOMAIN = "https://scora.cloudflareaccess.com";

function accessError(
  status: number,
  code: string,
  message: string,
): Response {
  return new Response(JSON.stringify({ error: { code, message } }), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}

type Jwks = ReturnType<typeof createRemoteJWKSet>;
const jwksByIssuer = new Map<string, Jwks>();

export function parseAccessAudList(raw: string | undefined): string[] {
  if (!raw?.trim()) return [];
  return raw
    .split(/[,\s]+/)
    .map((s) => s.trim())
    .filter(Boolean);
}

export function normalizeTeamDomain(raw: string | undefined): string {
  const t = (raw || DEFAULT_ACCESS_TEAM_DOMAIN).trim().replace(/\/$/, "");
  if (!t) return DEFAULT_ACCESS_TEAM_DOMAIN;
  if (t.startsWith("https://") || t.startsWith("http://")) return t;
  return `https://${t}`;
}

export function isAccessAdminEmail(email: string | undefined | null): boolean {
  return (email || "").trim().toLowerCase() === ACCESS_ADMIN_EMAIL;
}

/** Prefer Cf-Access-Jwt-Assertion; fall back to CF_Authorization cookie. */
export function extractAccessJwt(request: Request): string | null {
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

function jwksForIssuer(issuer: string): Jwks {
  let jwks = jwksByIssuer.get(issuer);
  if (!jwks) {
    jwks = createRemoteJWKSet(new URL(`${issuer}/cdn-cgi/access/certs`));
    jwksByIssuer.set(issuer, jwks);
  }
  return jwks;
}

export type AccessIdentity = {
  email: string;
  payload: JWTPayload;
};

export type AccessAuthEnv = {
  CF_ACCESS_AUD?: string;
  CF_ACCESS_TEAM_DOMAIN?: string;
};

/**
 * Verify Access JWT for any authenticated Access user (web map / tiles).
 * Returns identity on success, or an error Response.
 */
export async function requireAccessUser(
  request: Request,
  env: AccessAuthEnv,
): Promise<AccessIdentity | Response> {
  const audiences = parseAccessAudList(env.CF_ACCESS_AUD);
  if (audiences.length === 0) {
    return accessError(
      503,
      "access_aud_missing",
      "CF_ACCESS_AUD absent — le workflow doit synchroniser l’AUD Access sur le Worker.",
    );
  }
  const issuer = normalizeTeamDomain(env.CF_ACCESS_TEAM_DOMAIN);
  const token = extractAccessJwt(request);
  if (!token) {
    return accessError(
      401,
      "access_jwt_missing",
      "Jeton Cloudflare Access manquant (Cf-Access-Jwt-Assertion).",
    );
  }
  try {
    const { payload } = await jwtVerify(token, jwksForIssuer(issuer), {
      issuer,
      audience: audiences,
    });
    const email = String(payload.email || "").trim().toLowerCase();
    if (!email) {
      return accessError(
        401,
        "access_email_missing",
        "Jeton Access sans email.",
      );
    }
    return { email, payload };
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    return accessError(
      401,
      "access_jwt_invalid",
      `Jeton Access invalide: ${msg.slice(0, 160)}`,
    );
  }
}

/**
 * Verify Access JWT and require admin email.
 * Returns identity on success, or an error Response.
 */
export async function requireAccessAdmin(
  request: Request,
  env: AccessAuthEnv,
): Promise<AccessIdentity | Response> {
  const identity = await requireAccessUser(request, env);
  if (identity instanceof Response) return identity;
  if (!isAccessAdminEmail(identity.email)) {
    return accessError(
      403,
      "access_forbidden",
      "Action réservée à l’admin Access.",
    );
  }
  return identity;
}
