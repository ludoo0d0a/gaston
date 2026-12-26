import { hasValidAppApiKey } from "./auth.ts";

/** Web map gate — never uses APP_API_KEY alone for public map. */

/** Same thresholds as shared DangerZoneDistances. */
export function dangerRadiusMForVma(vma: number | null): number {
  if (vma != null && vma >= 110) return 4000;
  if (vma != null && vma >= 70) return 2000;
  return 300;
}

export function requireWebMapAccess(
  request: Request,
  env: Env,
): Response | null {
  const expected = env.WEB_MAP_API_KEY;
  if (!expected) return null;
  const header = request.headers.get("Authorization") ?? "";
  const bearer = /^Bearer\s+(.+)$/i.exec(header);
  const queryKey = new URL(request.url).searchParams.get("key");
  const got = bearer?.[1] || queryKey || "";
  if (got !== expected) {
    return new Response(
      JSON.stringify({
        error: {
          code: "unauthorized",
          message:
            "Missing or invalid WEB_MAP_API_KEY (Authorization: Bearer … or ?key=)",
        },
      }),
      {
        status: 401,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "no-store",
        },
      },
    );
  }
  return null;
}

/**
 * Tile endpoints for the web map **or** the mobile app (APP_API_KEY).
 * Accepts Bearer APP_API_KEY first, then falls back to [requireWebMapAccess].
 */
export function requireAppOrWebMapAccess(
  request: Request,
  env: Env,
): Response | null {
  if (hasValidAppApiKey(request, env)) return null;
  return requireWebMapAccess(request, env);
}
