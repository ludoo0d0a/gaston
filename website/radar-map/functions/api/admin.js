/**
 * Admin radar actions (Access email gate for writes).
 * Worker admin calls use Cloudflare Access JWT (no shared APP_API_KEY).
 *
 * POST body:
 *   action: "reload-radars" | "recompute-corridors" | "complete-addresses"
 *         | "set-radar-override" | "delete-radar-override" | "get-radar-override"
 *         | "recompute-radar-approaches" | "recompute-region"
 *   country: "<code>" | "all"
 *   region: Geofabrik key (for recompute-region)
 *   reset: true → remise à zéro (seed --replace)
 *   Advanced (optional): target, overture
 *   Override fields: radar_id, bidirectional, direction, disabled, note
 *   Single-radar recompute: radar_id, lat?, lon?, region?
 *
 * GET → countries + R2 tile manifest region/country stats (0 D1) + is_admin.
 */
import {
  COUNTRIES,
  expandCountrySelection,
  getCountry,
  countriesForUi,
} from "../_shared/countries.js";
import { pickGeofabrikRegion } from "../_shared/geofabrikRegion.js";
import { PIPELINE_REGIONS } from "../_shared/pipelineRegions.js";
import {
  accessEmail,
  workerAdmin,
} from "../_shared/workerAdmin.js";

const REF = "cursor/radar-road-geometry-api-7005";
const ADMIN = "ludovic.valente@gmail.com";
const REPO = "ludoo0d0a/gaston";
const API = "https://gaston-api.ludovic-valente.workers.dev";
const ACTIONS = `https://github.com/${REPO}/actions`;

function isAdminEmail(email) {
  return email === ADMIN;
}

function ghHint(name, inputs) {
  const flags = Object.entries(inputs)
    .filter(([, v]) => v !== "" && v != null)
    .map(([k, v]) => `-f ${k}=${v}`)
    .join(" ");
  return `gh workflow run "${name}" ${flags} --ref ${REF}`;
}

async function dispatchWorkflow(token, file, name, inputs) {
  if (!token) {
    return {
      ok: false,
      status: 409,
      error: "dispatch_token_missing",
      name,
      workflow: file,
      hint: ghHint(name, inputs),
      runs_url: `${ACTIONS}/workflows/${file}`,
      message:
        "Secret Pages GITHUB_DISPATCH_TOKEN absent. Lancez le workflow depuis GitHub Actions.",
    };
  }
  const res = await fetch(
    `https://api.github.com/repos/${REPO}/actions/workflows/${file}/dispatches`,
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${token}`,
        Accept: "application/vnd.github+json",
        "User-Agent": "gaston-radar-admin",
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ ref: REF, inputs }),
    },
  );
  const text = await res.text();
  return {
    ok: res.ok,
    status: res.status,
    name,
    workflow: file,
    inputs,
    runs_url: `${ACTIONS}/workflows/${file}`,
    github: text.slice(0, 400),
  };
}

function countryIdMatch(code, id) {
  const s = String(id || "");
  if (code === "FR") return s.startsWith("fr_");
  if (code === "LU") return s.startsWith("lu_") || s.startsWith("osm_node_");
  return false;
}

/**
 * Sample count near a country centroid — small fixed radius, no country-wide bbox.
 * Passing a full-country bbox made the Worker fall into lat-range + ORDER BY and
 * scan far more D1 rows than the 200 radar response suggests.
 * Uses Access JWT via workerAdmin (service binding preferred).
 */
async function countCountry(country, context) {
  const { bbox, code, label, flag } = country;
  const lat = (bbox.min_lat + bbox.max_lat) / 2;
  const lon = (bbox.min_lon + bbox.max_lon) / 2;
  const radiusKm = 20;
  try {
    const path =
      `/v1/public/radar-map?lat=${lat}&lon=${lon}` +
      `&radius_km=${radiusKm}&limit=200`;
    const data = await workerAdmin(
      context.env,
      context.request,
      "GET",
      path,
    );
    if (!data.ok || data.status >= 400) {
      return {
        ok: false,
        code,
        label,
        flag,
        status: data.status,
        error: data.message || data.error,
      };
    }
    const radars = (data.radars || []).filter((r) =>
      countryIdMatch(code, r.id),
    );
    return {
      ok: true,
      code,
      label,
      flag,
      radars: radars.length,
      approaches: data.meta?.count_approaches ?? 0,
      limited: Boolean(data.meta?.limited) || radars.length >= 200,
      sample_radius_km: radiusKm,
      rows_read: data.meta?.rows_read ?? data.meta?.d1_rows_read_estimate,
    };
  } catch (err) {
    return {
      ok: false,
      code,
      label,
      flag,
      error: String(err?.message || err),
    };
  }
}

async function fetchTilesManifest(context) {
  try {
    const got = await workerAdmin(
      context.env,
      context.request,
      "GET",
      "/v1/tiles/manifest",
    );
    if (!got.ok || got.status >= 400) return null;
    if (got?.version) return got;
    return null;
  } catch {
    return null;
  }
}

function mergeRegionRows(manifest) {
  const byKey = new Map(
    (manifest?.regions || []).map((r) => [r.region, r]),
  );
  return PIPELINE_REGIONS.map((def) => {
    const row = byKey.get(def.key);
    if (row) {
      return {
        ...row,
        label: def.label,
        country: row.country || def.country,
      };
    }
    return {
      region: def.key,
      label: def.label,
      country: def.country,
      radars: 0,
      with_approaches: 0,
      coverage_pct: 0,
      single_sens: 0,
      double_sens: 0,
      overrides: 0,
      missing_address: 0,
      last_computed_at: null,
      status: "pending",
      dataset_version: manifest?.version || null,
      github_run_url: manifest?.github_run_url || null,
    };
  });
}

export async function onRequestGet(context) {
  const email = accessEmail(context.request);
  const manifest = await fetchTilesManifest(context);
  // Manifest-only (0 D1). Never sample /v1/public/radar-map — that hung admin
  // on "Chargement…" when D1 Free was exhausted and no R2 tiles yet.
  const byCountry = COUNTRIES.map((c) => {
    const row = (manifest?.countries || []).find((x) => x.country === c.code);
    if (!manifest) {
      return {
        ok: false,
        code: c.code,
        label: c.label,
        flag: c.flag,
        radars: null,
        approaches: null,
        source: "pending-manifest",
        message: "Statistiques pas encore générées",
      };
    }
    return {
      ok: true,
      code: c.code,
      label: c.label,
      flag: c.flag,
      radars: row?.radars ?? 0,
      approaches: row?.with_approaches ?? 0,
      coverage_pct: row?.coverage_pct ?? 0,
      limited: false,
      source: "r2-manifest",
    };
  });
  return Response.json({
    ok: true,
    ref: REF,
    is_admin: isAdminEmail(email),
    admin_email: isAdminEmail(email) ? email : null,
    actions_url: ACTIONS,
    ...countriesForUi(),
    pipeline_regions: PIPELINE_REGIONS,
    counts_by_country: byCountry,
    regions: mergeRegionRows(manifest),
    tiles_manifest: manifest
      ? {
          version: manifest.version,
          generated_at: manifest.generated_at,
          counts: manifest.counts,
          github_run_url: manifest.github_run_url || null,
          source: "r2",
        }
      : null,
    workflows: Object.fromEntries(
      COUNTRIES.map((c) => [
        c.code,
        `${ACTIONS}/workflows/${c.seedWorkflow}`,
      ]).concat([
        ["osm", `${ACTIONS}/workflows/radar-approaches-osm.yml`],
        ["overture", `${ACTIONS}/workflows/radar-approaches-overture.yml`],
        ["tiles", `${ACTIONS}/workflows/radar-tiles.yml`],
      ]),
    ),
  });
}

export async function onRequestPost(context) {
  const email = accessEmail(context.request);
  if (!isAdminEmail(email)) {
    return Response.json(
      {
        error: "reserved_admin",
        message: "Action réservée à l’admin Access (ludovic.valente@gmail.com).",
      },
      { status: 403 },
    );
  }

  let body = {};
  try {
    body = await context.request.json();
  } catch {
    body = {};
  }

  const action = body.action || "reload-radars";

  if (
    action === "set-radar-override" ||
    action === "delete-radar-override" ||
    action === "get-radar-override"
  ) {
    const radarId = String(body.radar_id || "").trim();
    if (!radarId) {
      return Response.json(
        { ok: false, error: "bad_radar_id", message: "radar_id requis" },
        { status: 400 },
      );
    }
    if (action === "get-radar-override") {
      const got = await workerAdmin(
        context.env,
        context.request,
        "GET",
        `/v1/admin/radar-overrides?radar_id=${encodeURIComponent(radarId)}`,
      );
      return Response.json(got, { status: got.ok ? 200 : got.status || 502 });
    }
    if (action === "delete-radar-override") {
      const deleted = await workerAdmin(
        context.env,
        context.request,
        "DELETE",
        `/v1/admin/radar-overrides?radar_id=${encodeURIComponent(radarId)}`,
      );
      return Response.json(deleted, {
        status: deleted.ok ? 200 : deleted.status || 502,
      });
    }
    const saved = await workerAdmin(
      context.env,
      context.request,
      "PUT",
      "/v1/admin/radar-overrides",
      {
        radar_id: radarId,
        author: email,
        note: body.note == null ? null : String(body.note),
        disabled: body.disabled === true || body.disabled === "true",
        bidirectional:
          body.bidirectional === null || body.bidirectional === "null"
            ? null
            : body.bidirectional === undefined
              ? undefined
              : body.bidirectional === true ||
                body.bidirectional === "true" ||
                body.bidirectional === 1 ||
                body.bidirectional === "1",
        direction:
          body.direction === undefined
            ? undefined
            : body.direction == null || body.direction === ""
              ? null
              : String(body.direction),
      },
    );
    return Response.json(saved, { status: saved.ok ? 200 : saved.status || 502 });
  }

  if (action === "recompute-region") {
    const region = String(body.region || "").trim();
    if (!region || !PIPELINE_REGIONS.some((r) => r.key === region)) {
      return Response.json(
        {
          ok: false,
          error: "bad_region",
          message: `Région inconnue. Connues : ${PIPELINE_REGIONS.map((r) => r.key).join(", ")}`,
        },
        { status: 400 },
      );
    }
    const token = context.env.GITHUB_DISPATCH_TOKEN;
    const target = body.target === "local" ? "local" : "remote";
    const jobs = [
      await dispatchWorkflow(
        token,
        "radar-approaches-osm.yml",
        "Radar approaches (OSM)",
        {
          region,
          target,
          fixture: "false",
          limit: "",
          radar_ids: "",
        },
      ),
      await dispatchWorkflow(
        token,
        "radar-tiles.yml",
        "Radar tiles (R2)",
        {
          mode: "from-dumps",
          upload: "true",
        },
      ),
    ];
    const allOk = jobs.every((j) => j.ok);
    return Response.json(
      {
        ok: allOk,
        message: allOk
          ? `Recalcul ${region} lancé (OSM + tiles)`
          : "Échec partiel du dispatch",
        jobs,
      },
      { status: allOk ? 200 : 502 },
    );
  }

  if (action === "recompute-radar-approaches") {
    const radarId = String(body.radar_id || "").trim();
    if (!radarId) {
      return Response.json(
        { ok: false, error: "bad_radar_id", message: "radar_id requis" },
        { status: 400 },
      );
    }
    const region =
      String(body.region || "").trim() ||
      pickGeofabrikRegion(body.lat, body.lon, radarId);
    if (!region) {
      return Response.json(
        {
          ok: false,
          error: "bad_region",
          message: "region ou lat/lon requis pour choisir le PBF Geofabrik",
        },
        { status: 400 },
      );
    }
    // Refuse dispatch while Free D1 is exhausted (no heavy reads until reset).
    const quota = await workerAdmin(
      context.env,
      context.request,
      "GET",
      "/v1/admin/d1-quota",
    );
    const today = quota?.today;
    const readsLeft =
      (quota?.limits?.rows_read_day ?? 5_000_000) - (today?.rows_read ?? 0);
    const writesLeft =
      (quota?.limits?.rows_written_day ?? 100_000) - (today?.rows_written ?? 0);
    if (
      quota?.ok &&
      (today?.state === "blocked" ||
        today?.rows_read_pct >= 95 ||
        today?.rows_written_pct >= 95 ||
        readsLeft < 50_000 ||
        writesLeft < 1_000)
    ) {
      return Response.json(
        {
          ok: false,
          error: "d1_quota_blocked",
          message:
            "Quota D1 Free trop bas — recalcul reporté jusqu’à 00:00 UTC (reset).",
          quota,
          jobs: [],
        },
        { status: 429 },
      );
    }
    const token = context.env.GITHUB_DISPATCH_TOKEN;
    const target = body.target === "local" ? "local" : "remote";
    const job = await dispatchWorkflow(
      token,
      "radar-approaches-osm.yml",
      "Radar approaches (OSM)",
      {
        region,
        target,
        fixture: "false",
        limit: "1",
        radar_ids: radarId,
      },
    );
    return Response.json(
      {
        ok: job.ok,
        message: job.ok
          ? `Approches OSM relancées pour ${radarId} (${region})`
          : job.message || "Échec dispatch",
        jobs: [job],
      },
      { status: job.ok ? 200 : job.status || 502 },
    );
  }

  const country = body.country || "FR";
  const countries = expandCountrySelection(country);
  if (!countries) {
    return Response.json(
      {
        error: "bad_country",
        message: `Pays : ${COUNTRIES.map((c) => c.code).join(", ")} ou all.`,
      },
      { status: 400 },
    );
  }

  const target = body.target === "local" ? "local" : "remote";
  const reset = body.reset === true || body.reset === "true";
  const token = context.env.GITHUB_DISPATCH_TOKEN;
  const jobs = [];

  if (action === "reload-radars") {
    for (const code of countries) {
      const seed = getCountry(code);
      jobs.push(
        await dispatchWorkflow(token, seed.seedWorkflow, seed.seedName, {
          target,
          reset: reset ? "true" : "false",
        }),
      );
    }
  } else if (action === "recompute-corridors") {
    // One dispatch per country: FR → region=france (22-région matrix);
    // LU → luxembourg. "all" dispatches both.
    const regions = countries.map((code) => getCountry(code).geofabrikRegion);
    for (const region of regions) {
      jobs.push(
        await dispatchWorkflow(
          token,
          "radar-approaches-osm.yml",
          "Radar approaches (OSM)",
          {
            region,
            target,
            fixture: "false",
            limit: "",
          },
        ),
      );
    }
    if (body.overture === true || body.overture === "true") {
      // Overture workflow still uses single-region inputs (lorraine / luxembourg…).
      const overtureRegions =
        country === "all"
          ? ["lorraine", "luxembourg"]
          : countries[0] === "FR"
            ? ["lorraine"]
            : ["luxembourg"];
      for (const region of overtureRegions) {
        jobs.push(
          await dispatchWorkflow(
            token,
            "radar-approaches-overture.yml",
            "Radar approaches (Overture)",
            {
              region,
              target,
              fixture: "false",
              limit: "",
              release: "2026-12-16.0",
            },
          ),
        );
      }
    }
  } else if (action === "complete-addresses") {
    const geocodeCountry =
      country === "all" ? "all" : countries[0] === "FR" ? "FR" : "LU";
    jobs.push(
      await dispatchWorkflow(
        token,
        "radars-geocode.yml",
        "Radars geocode addresses",
        {
          country: geocodeCountry,
          target,
          force: "false",
        },
      ),
    );
  } else {
    return Response.json(
      {
        error: "unknown_action",
        message:
          "Actions : reload-radars | recompute-corridors | complete-addresses | set-radar-override | delete-radar-override | get-radar-override | recompute-radar-approaches | recompute-region",
      },
      { status: 400 },
    );
  }

  const allOk = jobs.every((j) => j.ok);
  const anyHint = jobs.find((j) => j.hint);
  return Response.json(
    {
      ok: allOk,
      action,
      country,
      reset: action === "reload-radars" ? reset : undefined,
      jobs,
      actions_url: ACTIONS,
      message: allOk
        ? "Workflow(s) démarré(s)."
        : anyHint?.message || "Au moins un workflow n’a pas pu être lancé.",
    },
    { status: allOk ? 202 : jobs[0]?.status || 409 },
  );
}
