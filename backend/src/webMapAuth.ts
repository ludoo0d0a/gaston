import { requireAccessUser } from "./accessAuth.ts";
import { hasValidAppApiKey, jsonError } from "./auth.ts";

/** Web map gate — never uses APP_API_KEY alone for public map. */

/** Same thresholds as shared DangerZoneDistances. */
export function dangerRadiusMForVma(vma: number | null): number {
  if (vma != null && vma >= 110) return 4000;
  if (vma != null && vma >= 70) return 2000;
  return 300;
}

/** True when Authorization Bearer or ?key= matches WEB_MAP_API_KEY. */
export function hasValidWebMapKey(request: Request, env: Env): boolean {
  const expected = env.WEB_MAP_API_KEY?.trim();
  if (!expected) return false;
  const header = request.headers.get("Authorization") ?? "";
  const bearer = /^Bearer\s+(.+)$/i.exec(header);
  const queryKey = new URL(request.url).searchParams.get("key");
  const got = bearer?.[1] || queryKey || "";
  return got === expected;
}

/**
 * Sync WEB_MAP-only check (tests / legacy). Prefer [requireWebDataAccess].
 * Never opens when WEB_MAP_API_KEY is unset — returns 401.
 */
export function requireWebMapAccess(
  request: Request,
  env: Env,
): Response | null {
  if (hasValidWebMapKey(request, env)) return null;
  return jsonError(
    401,
    "unauthorized",
    env.WEB_MAP_API_KEY?.trim()
      ? "Missing or invalid WEB_MAP_API_KEY (Authorization: Bearer … or ?key=)"
      : "WEB_MAP_API_KEY or Cloudflare Access JWT required",
  );
}

/**
 * Web data routes (`/v1/public/radar-map`, tiles for the map):
 * Accept WEB_MAP_API_KEY **or** a valid Cloudflare Access JWT.
 * Never open without credentials (even when WEB_MAP_API_KEY is unset).
 */
export async function requireWebDataAccess(
  request: Request,
  env: Env,
): Promise<Response | null> {
  if (hasValidWebMapKey(request, env)) return null;

  const audiencesConfigured = Boolean(env.CF_ACCESS_AUD?.trim());
  if (audiencesConfigured) {
    const access = await requireAccessUser(request, env);
    if (!(access instanceof Response)) return null;
    // Prefer a clear combined message when JWT is simply missing.
    if (access.status === 401) {
      try {
        const body = (await access.clone().json()) as {
          error?: { code?: string };
        };
        if (body?.error?.code === "access_jwt_missing") {
          return jsonError(
            401,
            "unauthorized",
            "Cloudflare Access JWT or WEB_MAP_API_KEY required",
          );
        }
      } catch {
        /* keep Access response */
      }
    }
    return access;
  }

  return jsonError(
    401,
    "unauthorized",
    "Cloudflare Access JWT or WEB_MAP_API_KEY required",
  );
}

/**
 * Tile endpoints for the web map **or** the mobile app (APP_API_KEY).
 * Accepts Bearer APP_API_KEY first, then WEB_MAP / Access JWT.
 */
export async function requireAppOrWebDataAccess(
  request: Request,
  env: Env,
): Promise<Response | null> {
  if (hasValidAppApiKey(request, env)) return null;
  return requireWebDataAccess(request, env);
}

/**
 * @deprecated Use [requireAppOrWebDataAccess] (async Access JWT).
 * Sync fallback: APP_API_KEY or WEB_MAP only (no Access).
 */
export function requireAppOrWebMapAccess(
  request: Request,
  env: Env,
): Response | null {
  if (hasValidAppApiKey(request, env)) return null;
  return requireWebMapAccess(request, env);
}
