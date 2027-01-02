import { requireAccessAdmin } from "./accessAuth";
import { jsonError, requireApiKey } from "./auth";
import { bumpDatasetVersion, getDatasetVersion } from "./datasetVersion";
import { getD1Quota } from "./d1Quota";
import { fuelForecast, fuelHistory } from "./fuel";
import { bboxAround, parseSearchParams } from "./geo";
import { workerErrorResponse } from "./httpErrors";
import { searchPois } from "./pois";
import {
  buildEtag,
  cellsKeyForBbox,
  etagMatches,
  matchLastGoodByUrl,
  matchTileCache,
  notModifiedResponse,
  putLastGoodByUrl,
  putTileCache,
  withCacheHeaders,
} from "./publicMapCache";
import { searchPublicRadarMap } from "./publicRadarMap";
import {
  deleteOverride,
  getOverride,
  loadOverridesMap,
  upsertOverride,
} from "./radarOverrides";
import {
  requireAppOrWebDataAccess,
  requireWebDataAccess,
} from "./webMapAuth";
import { searchRadarRoads } from "./radarRoads";
import {
  getRadarCellTile,
  getRadarTilesManifest,
  getR2TileJson,
  putR2TileJson,
} from "./r2Tiles";
import { assembleFromTiles } from "./radarTileServe";
import { manifestFallbackVersions } from "./radarTileScheme";
import {
  cachedFuelFrResponse,
  getFuelFrCellTile,
  getFuelFrManifest,
} from "./fuelFrTiles";
import {
  getIrveFrCellTile,
  getIrveFrTilesManifest,
} from "./irveFrTiles";
import { assembleIrveFrFromTiles } from "./irveFrServe";
import { estimateTollFromEnv } from "./toll";
import { searchZones } from "./zones";

export default {
  async fetch(
    request: Request,
    env: Env,
    ctx: ExecutionContext,
  ): Promise<Response> {
    try {
      return await handleFetch(request, env, ctx);
    } catch (err) {
      const url = new URL(request.url);
      if (
        request.method === "GET" &&
        (url.pathname === "/v1/public/radar-map" ||
          url.pathname === "/v1/radar-roads")
      ) {
        const stale = await matchLastGoodByUrl(request);
        if (stale) return withCors(stale);
      }
      return withCors(workerErrorResponse(err));
    }
  },
} satisfies ExportedHandler<Env>;

async function handleFetch(
  request: Request,
  env: Env,
  ctx: ExecutionContext,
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

  // Web map payload — Access JWT (Pages proxy) or WEB_MAP_API_KEY; never open.
  if (request.method === "GET" && url.pathname === "/v1/public/radar-map") {
    const webAuth = await requireWebDataAccess(request, env);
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
    const box = hasBbox
      ? { minLat, maxLat, minLon, maxLon }
      : bboxAround(parsed.lat, parsed.lon, Math.min(50, parsed.radiusKm || 15));
    const limit = Math.min(200, parsed.limit);
    const centerLat = hasBbox ? (minLat + maxLat) / 2 : parsed.lat;
    const centerLon = hasBbox ? (minLon + maxLon) / 2 : parsed.lon;

    // Prefer precomputed R2 geohash tiles (0 D1). Fall back to D1 path if no manifest.
    const assembled = await assembleFromTiles(env, {
      minLat: box.minLat,
      maxLat: box.maxLat,
      minLon: box.minLon,
      maxLon: box.maxLon,
      centerLat,
      centerLon,
      limit,
      kind: "radar-map",
    });
    const version =
      assembled?.version || (await getDatasetVersion(env));
    const cellsKey = cellsKeyForBbox(
      box.minLat,
      box.maxLat,
      box.minLon,
      box.maxLon,
    );
    const extra = `p=${provider || ""}|lim=${limit}|tiles=${assembled ? 1 : 0}`;
    const etag = buildEtag(version, "radar-map", cellsKey, extra);
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, version));
    }
    const cached = await matchTileCache("radar-map", version, cellsKey, extra);
    if (cached) return withCors(withCacheHeaders(cached, etag, version, "hit"));

    if (assembled) {
      const res = withCacheHeaders(json(assembled.body), etag, version, "miss");
      ctx.waitUntil(
        Promise.all([
          putTileCache("radar-map", version, cellsKey, extra, res.clone(), etag),
          putLastGoodByUrl(request, res.clone()),
        ]),
      );
      return res;
    }

    const fromR2 = await getR2TileJson(env, "radar-map", version, cellsKey, extra);
    if (fromR2) {
      const r2Res = withCacheHeaders(
        new Response(JSON.stringify(fromR2), {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "x-gaston-cache": "r2",
          },
        }),
        etag,
        version,
        "hit",
      );
      ctx.waitUntil(putTileCache("radar-map", version, cellsKey, extra, r2Res.clone(), etag));
      return withCors(r2Res);
    }

    const body = await searchPublicRadarMap(env, {
      lat: parsed.lat,
      lon: parsed.lon,
      radiusKm: parsed.radiusKm,
      minLat: hasBbox ? minLat : undefined,
      maxLat: hasBbox ? maxLat : undefined,
      minLon: hasBbox ? minLon : undefined,
      maxLon: hasBbox ? maxLon : undefined,
      provider,
      limit,
    });
    body.meta.dataset_version = version;
    const res = withCacheHeaders(json(body), etag, version, "miss");
    ctx.waitUntil(
      Promise.all([
        putTileCache("radar-map", version, cellsKey, extra, res.clone(), etag),
        putLastGoodByUrl(request, res.clone()),
        putR2TileJson(env, "radar-map", version, cellsKey, extra, body),
      ]),
    );
    return res;
  }

  // Tile manifest / single cell (0 D1 when R2 present).
  // Auth: APP_API_KEY (mobile) or Access JWT / WEB_MAP_API_KEY (web).
  if (request.method === "GET" && url.pathname === "/v1/tiles/manifest") {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const manifest = await getRadarTilesManifest(env);
    if (!manifest) {
      return withCors(
        jsonError(404, "no_manifest", "Radar tiles manifest not published yet"),
      );
    }
    const etag = `W/"manifest:${manifest.version}"`;
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, manifest.version));
    }
    return withCors(
      new Response(JSON.stringify(manifest), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=60",
          etag,
          "x-gaston-dataset-version": manifest.version,
          "x-gaston-cache": "r2-manifest",
        },
      }),
    );
  }

  if (request.method === "GET" && url.pathname.startsWith("/v1/tiles/")) {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const cell = decodeURIComponent(url.pathname.slice("/v1/tiles/".length));
    if (!cell || cell.includes("/")) {
      return withCors(jsonError(400, "bad_cell", "Expected /v1/tiles/{geohash}"));
    }
    const manifest = await getRadarTilesManifest(env);
    if (!manifest?.version) {
      return withCors(jsonError(404, "no_manifest", "No tile manifest"));
    }
    const etag = `W/"${manifest.version}:${cell}"`;
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, manifest.version));
    }
    // Same fallback chain as assembleFromTiles — without previous_version /
    // legacy versioned keys, mobile gets 404 for Lorraine while the web map
    // still assembles corridors (GAS-39).
    const tile = await getRadarCellTile(
      env,
      manifest.version,
      cell,
      manifestFallbackVersions(manifest),
    );
    if (!tile) {
      return withCors(jsonError(404, "no_tile", `No tile for cell ${cell}`));
    }
    return withCors(
      new Response(JSON.stringify(tile), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=60, stale-while-revalidate=600",
          etag,
          "x-gaston-dataset-version": manifest.version,
        },
      }),
    );
  }

  // French fuel R2 tiles (modular; sibling of IRVE stations/irve-fr/v1/).
  if (
    request.method === "GET" &&
    url.pathname === "/v1/stations/fuel-fr/manifest"
  ) {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const cacheUrl = new URL(request.url);
    cacheUrl.search = "";
    return withCors(
      await cachedFuelFrResponse(request, cacheUrl.toString(), async () => {
        const manifest = await getFuelFrManifest(env);
        if (!manifest) {
          return jsonError(
            404,
            "no_manifest",
            "Fuel-fr tiles manifest not published yet",
          );
        }
        const etag = `W/"fuel-fr-manifest:${manifest.version}"`;
        if (etagMatches(request.headers.get("if-none-match"), etag)) {
          return notModifiedResponse(etag, manifest.version);
        }
        return new Response(JSON.stringify(manifest), {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "cache-control": "public, max-age=60, stale-while-revalidate=600",
            etag,
            "x-gaston-dataset-version": manifest.version,
            "x-gaston-cache": "r2-fuel-fr-manifest",
          },
        });
      }),
    );
  }

  if (
    request.method === "GET" &&
    url.pathname.startsWith("/v1/stations/fuel-fr/")
  ) {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const cell = decodeURIComponent(
      url.pathname.slice("/v1/stations/fuel-fr/".length),
    );
    if (!cell || cell.includes("/") || cell === "manifest") {
      return withCors(
        jsonError(400, "bad_cell", "Expected /v1/stations/fuel-fr/{geohash}"),
      );
    }
    const cacheUrl = new URL(request.url);
    cacheUrl.search = "";
    return withCors(
      await cachedFuelFrResponse(request, cacheUrl.toString(), async () => {
        const manifest = await getFuelFrManifest(env);
        if (!manifest?.version) {
          return jsonError(404, "no_manifest", "No fuel-fr tile manifest");
        }
        const etag = `W/"fuel-fr:${manifest.version}:${cell}"`;
        if (etagMatches(request.headers.get("if-none-match"), etag)) {
          return notModifiedResponse(etag, manifest.version);
        }
        const tile = await getFuelFrCellTile(env, cell);
        if (!tile) {
          return jsonError(404, "no_tile", `No fuel-fr tile for cell ${cell}`);
        }
        return new Response(JSON.stringify(tile), {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "cache-control": "public, max-age=60, stale-while-revalidate=600",
            etag,
            "x-gaston-dataset-version": manifest.version,
            "x-gaston-cache": "r2-fuel-fr-cell",
          },
        });
      }),
    );
  }

  // French IRVE station tiles (R2) — same auth / ETag conventions as radar tiles.
  if (request.method === "GET" && url.pathname === "/v1/stations/irve-fr/manifest") {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const manifest = await getIrveFrTilesManifest(env);
    if (!manifest) {
      return withCors(
        jsonError(404, "no_manifest", "IRVE FR tiles manifest not published yet"),
      );
    }
    const etag = `W/"irve-fr-manifest:${manifest.version}"`;
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, manifest.version));
    }
    return withCors(
      new Response(JSON.stringify(manifest), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=60",
          etag,
          "x-gaston-dataset-version": manifest.version,
          "x-gaston-cache": "r2-irve-fr-manifest",
        },
      }),
    );
  }

  if (
    request.method === "GET" &&
    url.pathname.startsWith("/v1/stations/irve-fr/tiles/")
  ) {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const cell = decodeURIComponent(
      url.pathname.slice("/v1/stations/irve-fr/tiles/".length),
    );
    if (!cell || cell.includes("/")) {
      return withCors(
        jsonError(400, "bad_cell", "Expected /v1/stations/irve-fr/tiles/{geohash}"),
      );
    }
    const manifest = await getIrveFrTilesManifest(env);
    if (!manifest?.version) {
      return withCors(jsonError(404, "no_manifest", "No IRVE FR tile manifest"));
    }
    const etag = `W/"irve-fr:${manifest.version}:${cell}"`;
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, manifest.version));
    }
    const tile = await getIrveFrCellTile(env, cell);
    if (!tile) {
      return withCors(jsonError(404, "no_tile", `No IRVE FR tile for cell ${cell}`));
    }
    return withCors(
      new Response(JSON.stringify(tile), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=60, stale-while-revalidate=600",
          etag,
          "x-gaston-dataset-version": manifest.version,
        },
      }),
    );
  }

  // Optional bbox/radius assemble from intersecting IRVE tiles (still 0 D1).
  if (request.method === "GET" && url.pathname === "/v1/stations/irve-fr") {
    const tileAuth = await requireAppOrWebDataAccess(request, env);
    if (tileAuth) return withCors(tileAuth);
    const parsed = parseSearchParams(url);
    if ("error" in parsed) {
      return withCors(jsonError(400, "bad_request", parsed.error));
    }
    const minLatRaw = url.searchParams.get("min_lat");
    const maxLatRaw = url.searchParams.get("max_lat");
    const minLonRaw = url.searchParams.get("min_lon");
    const maxLonRaw = url.searchParams.get("max_lon");
    const minLat = minLatRaw == null ? NaN : Number(minLatRaw);
    const maxLat = maxLatRaw == null ? NaN : Number(maxLatRaw);
    const minLon = minLonRaw == null ? NaN : Number(minLonRaw);
    const maxLon = maxLonRaw == null ? NaN : Number(maxLonRaw);
    const hasBbox =
      Number.isFinite(minLat) &&
      Number.isFinite(maxLat) &&
      Number.isFinite(minLon) &&
      Number.isFinite(maxLon);
    const box = hasBbox
      ? { minLat, maxLat, minLon, maxLon }
      : bboxAround(parsed.lat, parsed.lon, Math.min(50, parsed.radiusKm || 15));
    const assembled = await assembleIrveFrFromTiles(env, {
      minLat: box.minLat,
      maxLat: box.maxLat,
      minLon: box.minLon,
      maxLon: box.maxLon,
    });
    if (!assembled) {
      return withCors(
        jsonError(404, "no_manifest", "IRVE FR tiles not published yet"),
      );
    }
    const etag = `W/"irve-fr-bbox:${assembled.version}:${assembled.cells.join("+")}"`;
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, assembled.version));
    }
    return withCors(
      new Response(JSON.stringify(assembled.body), {
        status: 200,
        headers: {
          "content-type": "application/json; charset=utf-8",
          "cache-control": "public, max-age=60, stale-while-revalidate=600",
          etag,
          "x-gaston-dataset-version": assembled.version,
          "x-gaston-cache": "r2-irve-fr-bbox",
        },
      }),
    );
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
    const box = bboxAround(
      parsed.lat,
      parsed.lon,
      Math.min(50, parsed.radiusKm || 15),
    );
    const assembled = await assembleFromTiles(env, {
      minLat: box.minLat,
      maxLat: box.maxLat,
      minLon: box.minLon,
      maxLon: box.maxLon,
      centerLat: parsed.lat,
      centerLon: parsed.lon,
      limit: parsed.limit,
      kind: "radar-roads",
    });
    const version =
      assembled?.version || (await getDatasetVersion(env));
    const cellsKey = cellsKeyForBbox(
      box.minLat,
      box.maxLat,
      box.minLon,
      box.maxLon,
    );
    const extra = `p=${provider || ""}|lim=${parsed.limit}|tiles=${assembled ? 1 : 0}`;
    const etag = buildEtag(version, "radar-roads", cellsKey, extra);
    if (etagMatches(request.headers.get("if-none-match"), etag)) {
      return withCors(notModifiedResponse(etag, version));
    }
    const cached = await matchTileCache(
      "radar-roads",
      version,
      cellsKey,
      extra,
    );
    if (cached) return withCors(withCacheHeaders(cached, etag, version, "hit"));

    if (assembled) {
      // Shape for app client: radars + approaches (+ meta).
      const roadsBody = {
        radars: (assembled.body.radars as object[]).map((r) => {
          const row = r as { id: string; lat: number; lon: number; vma?: number | null };
          return {
            id: row.id,
            lat: row.lat,
            lon: row.lon,
            vma: row.vma ?? null,
          };
        }),
        approaches: assembled.body.approaches,
        meta: assembled.body.meta,
      };
      const res = withCacheHeaders(json(roadsBody), etag, version, "miss");
      ctx.waitUntil(
        Promise.all([
          putTileCache("radar-roads", version, cellsKey, extra, res.clone(), etag),
          putLastGoodByUrl(request, res.clone()),
        ]),
      );
      return res;
    }

    const fromR2 = await getR2TileJson(
      env,
      "radar-roads",
      version,
      cellsKey,
      extra,
    );
    if (fromR2) {
      const r2Res = withCacheHeaders(
        new Response(JSON.stringify(fromR2), {
          status: 200,
          headers: {
            "content-type": "application/json; charset=utf-8",
            "x-gaston-cache": "r2",
          },
        }),
        etag,
        version,
        "hit",
      );
      ctx.waitUntil(
        putTileCache("radar-roads", version, cellsKey, extra, r2Res.clone(), etag),
      );
      return withCors(r2Res);
    }

    const body = await searchRadarRoads(
      env,
      parsed.lat,
      parsed.lon,
      parsed.radiusKm,
      provider,
      parsed.limit,
    );
    body.meta.dataset_version = version;
    const res = withCacheHeaders(json(body), etag, version, "miss");
    ctx.waitUntil(
      Promise.all([
        putTileCache("radar-roads", version, cellsKey, extra, res.clone(), etag),
        putLastGoodByUrl(request, res.clone()),
        putR2TileJson(env, "radar-roads", version, cellsKey, extra, body),
      ]),
    );
    return res;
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
}

async function handleAdmin(
  request: Request,
  env: Env,
  url: URL,
  accessEmail: string,
): Promise<Response> {
  // D1+R2 Free quota (GraphQL Analytics only — never touches D1).
  // Cached ~5 min. Never return HTTP 502: Pages/CF edge may replace 502
  // Function responses with an HTML error page ("HTTP 502 (réponse HTML)").
  if (request.method === "GET" && url.pathname === "/v1/admin/d1-quota") {
    const body = await getD1Quota(env);
    const status =
      body.ok
        ? 200
        : body.error === "analytics_token_missing" ||
            body.error === "account_id_missing"
          ? 503
          : 200;
    return new Response(JSON.stringify(body), {
      status,
      headers: {
        "content-type": "application/json; charset=utf-8",
        "cache-control": body.ok ? "private, max-age=60" : "no-store",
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
      await bumpDatasetVersion(env, "override");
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
    if (deleted) await bumpDatasetVersion(env, "override-delete");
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
      "Authorization, Content-Type, Cf-Access-Jwt-Assertion, If-None-Match",
    "access-control-expose-headers":
      "ETag, Retry-After, X-Gaston-Cache, X-Gaston-Dataset-Version",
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
