import { requireAccessAdmin } from "./accessAuth";
import { jsonError, requireApiKey } from "./auth";
import { getD1Quota } from "./d1Quota";
import { fuelForecast, fuelHistory } from "./fuel";
import { parseSearchParams } from "./geo";
import { searchPois } from "./pois";
import { searchPublicRadarMap } from "./publicRadarMap";
import {
  deleteOverride,
  getOverride,
  loadOverridesMap,
  upsertOverride,
} from "./radarOverrides";
import { requireWebMapAccess } from "./webMapAuth";
import { searchRadarRoads } from "./radarRoads";
import { estimateTollFromEnv } from "./toll";
import { searchZones } from "./zones";

export default {
  async fetch(
    request: Request,
    env: Env,
    _ctx: ExecutionContext,
  ): Promise<Response> {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }

    const url = new URL(request.url);

    if (request.method === "GET" && url.pathname === "/health") {
      return json({
        ok: true,
        service: "gaston-api",
        phase: "we-fuel-toll-radar-roads",
      });
    }

    // Public read-only map API — never accepts APP_API_KEY; optional WEB_MAP_API_KEY.
    if (request.method === "GET" && url.pathname === "/v1/public/radar-map") {
      const webAuth = requireWebMapAccess(request, env);
      if (webAuth) return withCors(webAuth);
      const parsed = parseSearchParams(url);
      if ("error" in parsed) {
        return withCors(jsonError(400, "bad_request", parsed.error));
      }
      const provider =
        url.searchParams.get("provider") || parsed.source || null;
      const minLatRaw = url.searchParams.get("min_lat");
      const maxLatRaw = url.searchParams.get("max_lat");
      const minLonRaw = url.searchParams.get("min_lon");
      const maxLonRaw = url.searchParams.get("max_lon");
      const minLat = minLatRaw == null ? NaN : Number(minLatRaw);
      const maxLat = maxLatRaw == null ? NaN : Number(maxLatRaw);
      const minLon = minLonRaw == null ? NaN : Number(minLonRaw);
      const maxLon = maxLonRaw == null ? NaN : Number(maxLonRaw);
      const hasBbox =
        minLatRaw != null &&
        maxLatRaw != null &&
        minLonRaw != null &&
        maxLonRaw != null &&
        Number.isFinite(minLat) &&
        Number.isFinite(maxLat) &&
        Number.isFinite(minLon) &&
        Number.isFinite(maxLon);
      const body = await searchPublicRadarMap(env, {
        lat: parsed.lat,
        lon: parsed.lon,
        radiusKm: parsed.radiusKm,
        minLat: hasBbox ? minLat : undefined,
        maxLat: hasBbox ? maxLat : undefined,
        minLon: hasBbox ? minLon : undefined,
        maxLon: hasBbox ? maxLon : undefined,
        provider,
        limit: Math.min(200, parsed.limit),
      });
      return json(body);
    }

    // Admin (Access JWT + email allowlist). Not APP_API_KEY — that stays for the mobile app.
    if (url.pathname.startsWith("/v1/admin/")) {
      const access = await requireAccessAdmin(request, env);
      if (access instanceof Response) return withCors(access);
      return withCors(await handleAdmin(request, env, url, access.email));
    }

    const authError = requireApiKey(request, env);
    if (authError) {
      return withCors(authError);
    }

    if (request.method === "GET" && url.pathname === "/v1/pois") {
      const parsed = parseSearchParams(url);
      if ("error" in parsed) {
        return withCors(jsonError(400, "bad_request", parsed.error));
      }
      const body = await searchPois(
        env,
        parsed.lat,
        parsed.lon,
        parsed.radiusKm,
        parsed.source,
        parsed.limit,
      );
      return geoJson(body);
    }

    if (request.method === "GET" && url.pathname === "/v1/zones") {
      const parsed = parseSearchParams(url);
      if ("error" in parsed) {
        return withCors(jsonError(400, "bad_request", parsed.error));
      }
      const body = await searchZones(
        env,
        parsed.lat,
        parsed.lon,
        parsed.radiusKm,
        parsed.source,
        parsed.limit,
      );
      return geoJson(body);
    }

    if (request.method === "GET" && url.pathname === "/v1/radar-roads") {
      const parsed = parseSearchParams(url);
      if ("error" in parsed) {
        return withCors(jsonError(400, "bad_request", parsed.error));
      }
      const provider =
        url.searchParams.get("provider") || parsed.source || null;
      const body = await searchRadarRoads(
        env,
        parsed.lat,
        parsed.lon,
        parsed.radiusKm,
        provider,
        parsed.limit,
      );
      return json(body);
    }

    if (request.method === "GET" && url.pathname === "/v1/fuel/history") {
      const country = (url.searchParams.get("country") || "FR").toUpperCase();
      const fuel = url.searchParams.get("fuel") || "gazole";
      const from = url.searchParams.get("from");
      if (!/^[A-Z]{2}$/.test(country)) {
        return withCors(jsonError(400, "bad_request", "country must be ISO-2"));
      }
      const body = await fuelHistory(env, country, fuel, from);
      return json(body);
    }

    if (request.method === "GET" && url.pathname === "/v1/fuel/forecast") {
      const country = (url.searchParams.get("country") || "FR").toUpperCase();
      const fuel = url.searchParams.get("fuel") || "gazole";
      if (!/^[A-Z]{2}$/.test(country)) {
        return withCors(jsonError(400, "bad_request", "country must be ISO-2"));
      }
      const body = await fuelForecast(env, country, fuel);
      return json(body);
    }

    if (request.method === "POST" && url.pathname === "/v1/toll/estimate") {
      let body: unknown;
      try {
        body = await request.json();
      } catch {
        return withCors(jsonError(400, "bad_request", "invalid JSON body"));
      }
      const obj = body as {
        points?: unknown;
        vehicle_class?: unknown;
      };
      const pointsRaw = obj.points;
      const vehicleClass = Number(obj.vehicle_class ?? 1);
      if (!Array.isArray(pointsRaw) || pointsRaw.length < 2) {
        return withCors(
          jsonError(400, "bad_request", "points must be [[lat,lon], ...] with ≥2"),
        );
      }
      const points: Array<[number, number]> = [];
      for (const p of pointsRaw) {
        if (!Array.isArray(p) || p.length < 2) {
          return withCors(jsonError(400, "bad_request", "each point must be [lat,lon]"));
        }
        const lat = Number(p[0]);
        const lon = Number(p[1]);
        if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
          return withCors(jsonError(400, "bad_request", "lat/lon must be numbers"));
        }
        points.push([lat, lon]);
      }
      if (![1, 2, 3, 4, 5].includes(vehicleClass)) {
        return withCors(
          jsonError(400, "bad_request", "vehicle_class must be 1–5"),
        );
      }
      const estimated = await estimateTollFromEnv(env, points, vehicleClass);
      if (!estimated.ok) {
        return withCors(
          jsonError(estimated.status, estimated.code, estimated.message),
        );
      }
      return json(estimated.result);
    }

    return withCors(
      jsonError(404, "not_found", `No route for ${url.pathname}`),
    );
  },
} satisfies ExportedHandler<Env>;

async function handleAdmin(
  request: Request,
  env: Env,
  url: URL,
  accessEmail: string,
): Promise<Response> {
  // D1 Free quota (GraphQL Analytics). Cached ~5 min on the Worker.
  if (request.method === "GET" && url.pathname === "/v1/admin/d1-quota") {
    const body = await getD1Quota(env);
    const status =
      body.ok
        ? 200
        : body.error === "analytics_token_missing" ||
            body.error === "account_id_missing"
          ? 503
          : 502;
    return new Response(JSON.stringify(body), {
      status,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "cache-control": "private, max-age=60",
      },
    });
  }

  // Manual radar overrides. Survives zone re-imports.
  if (
    request.method === "GET" &&
    url.pathname === "/v1/admin/radar-overrides"
  ) {
    const radarId = url.searchParams.get("radar_id");
    if (radarId) {
      const one = await getOverride(env, radarId);
      return jsonBare({ ok: true, override: one });
    }
    const all = [...(await loadOverridesMap(env)).values()];
    return jsonBare({ ok: true, overrides: all });
  }

  if (
    request.method === "PUT" &&
    url.pathname === "/v1/admin/radar-overrides"
  ) {
    let body: unknown;
    try {
      body = await request.json();
    } catch {
      return jsonError(400, "bad_request", "invalid JSON body");
    }
    const obj = body as {
      radar_id?: unknown;
      bidirectional?: unknown;
      direction?: unknown;
      disabled?: unknown;
      author?: unknown;
      note?: unknown;
    };
    const radarId = String(obj.radar_id || "").trim();
    if (!radarId) {
      return jsonError(400, "bad_request", "radar_id required");
    }
    const author = String(obj.author || accessEmail || "").trim();
    if (!author) {
      return jsonError(400, "bad_request", "author required");
    }
    try {
      const override = await upsertOverride(env, {
        radar_id: radarId,
        author,
        note: obj.note == null ? undefined : String(obj.note),
        disabled:
          obj.disabled === undefined ? undefined : Boolean(obj.disabled),
        bidirectional:
          obj.bidirectional === undefined
            ? undefined
            : obj.bidirectional === null
              ? null
              : Boolean(obj.bidirectional),
        direction:
          obj.direction === undefined
            ? undefined
            : obj.direction === null
              ? null
              : String(obj.direction),
      });
      return jsonBare({ ok: true, override });
    } catch (err) {
      return jsonError(
        400,
        "bad_request",
        String((err as Error)?.message || err),
      );
    }
  }

  if (
    request.method === "DELETE" &&
    url.pathname === "/v1/admin/radar-overrides"
  ) {
    const radarId = (url.searchParams.get("radar_id") || "").trim();
    if (!radarId) {
      return jsonError(400, "bad_request", "radar_id required");
    }
    const deleted = await deleteOverride(env, radarId);
    return jsonBare({ ok: true, deleted });
  }

  return jsonError(404, "not_found", `No admin route for ${url.pathname}`);
}

function jsonBare(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
    },
  });
}

function json(data: unknown, status = 200): Response {
  return withCors(
    new Response(JSON.stringify(data), {
      status,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "cache-control": status === 200 ? "public, max-age=60" : "no-store",
      },
    }),
  );
}

function geoJson(data: unknown): Response {
  return withCors(
    new Response(JSON.stringify(data), {
      status: 200,
      headers: {
        "content-type": "application/geo+json; charset=utf-8",
        "cache-control": "public, max-age=60",
      },
    }),
  );
}

function corsHeaders(): HeadersInit {
  return {
    "access-control-allow-origin": "*",
    "access-control-allow-methods": "GET, POST, PUT, DELETE, OPTIONS",
    "access-control-allow-headers":
      "Authorization, Content-Type, Cf-Access-Jwt-Assertion",
  };
}

function withCors(response: Response): Response {
  const headers = new Headers(response.headers);
  for (const [k, v] of Object.entries(corsHeaders())) {
    headers.set(k, v);
  }
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}
