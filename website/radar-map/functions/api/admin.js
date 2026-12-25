/**
 * Admin radar actions (Access email gate for writes).
 *
 * POST body:
 *   action: "reload-radars" | "recompute-corridors"
 *   country: "FR" | "LU" | "all"
 *   reset: true → remise à zéro (seed --replace)
 *   Advanced (optional): target, region, overture
 *
 * GET → live counts + recent workflow hints.
 */
const REF = "cursor/radar-road-geometry-api-7005";
const ADMIN = "ludovic.valente@gmail.com";
const REPO = "ludoo0d0a/gaston";
const API = "https://gaston-api.ludovic-valente.workers.dev";
const ACTIONS = `https://github.com/${REPO}/actions`;

const SEEDS = {
  FR: {
    file: "radars-seed-france.yml",
    name: "Radars seed France",
    source: "data.gouv (liste des radars fixes)",
  },
  LU: {
    file: "radars-seed-luxembourg.yml",
    name: "Radars seed Luxembourg",
    source: "PCH / data.public.lu (CC0) + OSM complément",
  },
};

const REGIONS = {
  FR: "lorraine",
  LU: "luxembourg",
};

function countriesOf(country) {
  if (country === "all") return ["FR", "LU"];
  if (country === "FR" || country === "LU") return [country];
  return null;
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
        "Secret Pages GITHUB_DISPATCH_TOKEN absent. Vous pouvez lancer le workflow depuis GitHub Actions, ou au push de la branche.",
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

async function countNear(lat, lon, radiusKm) {
  try {
    const url = `${API}/v1/public/radar-map?lat=${lat}&lon=${lon}&radius_km=${radiusKm}&limit=200`;
    const res = await fetch(url, { headers: { Accept: "application/json" } });
    if (!res.ok) return { ok: false, status: res.status };
    const data = await res.json();
    const radars = data.radars || [];
    const fr = radars.filter((r) => String(r.id).startsWith("fr_")).length;
    const lu = radars.filter(
      (r) =>
        String(r.id).startsWith("lu_") || String(r.id).startsWith("osm_node_"),
    ).length;
    return {
      ok: true,
      radars: data.meta?.count_radars ?? radars.length,
      approaches: data.meta?.count_approaches ?? 0,
      limited: Boolean(data.meta?.limited),
      total_candidates: data.meta?.total_candidates ?? radars.length,
      fr,
      lu,
    };
  } catch (err) {
    return { ok: false, error: String(err?.message || err) };
  }
}

export async function onRequestGet() {
  const [lorraine, esch, audun] = await Promise.all([
    countNear(49.12, 6.18, 80),
    countNear(49.5, 5.98, 25),
    countNear(49.457781, 5.961199, 8),
  ]);
  return Response.json({
    ok: true,
    ref: REF,
    actions_url: ACTIONS,
    counts: {
      lorraine_overview: lorraine,
      esch_border: esch,
      audun: audun,
    },
    workflows: {
      france: `${ACTIONS}/workflows/radars-seed-france.yml`,
      luxembourg: `${ACTIONS}/workflows/radars-seed-luxembourg.yml`,
      osm: `${ACTIONS}/workflows/radar-approaches-osm.yml`,
      overture: `${ACTIONS}/workflows/radar-approaches-overture.yml`,
    },
  });
}

export async function onRequestPost(context) {
  const email = (
    context.request.headers.get("Cf-Access-Authenticated-User-Email") || ""
  ).toLowerCase();
  if (email !== ADMIN) {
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
  const country = body.country || "FR";
  const countries = countriesOf(country);
  if (!countries) {
    return Response.json(
      { error: "bad_country", message: "Pays : FR, LU ou all." },
      { status: 400 },
    );
  }

  const target = body.target === "local" ? "local" : "remote";
  const reset = body.reset === true || body.reset === "true";
  const token = context.env.GITHUB_DISPATCH_TOKEN;
  const jobs = [];

  if (action === "reload-radars") {
    for (const c of countries) {
      const seed = SEEDS[c];
      jobs.push(
        await dispatchWorkflow(token, seed.file, seed.name, {
          target,
          reset: reset ? "true" : "false",
        }),
      );
    }
  } else if (action === "recompute-corridors") {
    const regionDefault =
      body.region ||
      (countries.length === 1 ? REGIONS[countries[0]] : "lorraine");
    const regions =
      country === "all"
        ? ["lorraine", "luxembourg"]
        : [body.region || REGIONS[countries[0]]];
    for (const region of regions) {
      jobs.push(
        await dispatchWorkflow(
          token,
          "radar-approaches-osm.yml",
          "Radar approaches (OSM)",
          {
            region: region || regionDefault,
            target,
            fixture: "false",
            limit: body.limit || "",
          },
        ),
      );
    }
    if (body.overture === true || body.overture === "true") {
      for (const region of regions) {
        jobs.push(
          await dispatchWorkflow(
            token,
            "radar-approaches-overture.yml",
            "Radar approaches (Overture)",
            {
              region: region || regionDefault,
              target,
              fixture: "false",
              limit: body.limit || "",
              release: body.release || "2026-12-16.0",
            },
          ),
        );
      }
    }
  } else {
    return Response.json(
      {
        error: "unknown_action",
        message: "Actions : reload-radars | recompute-corridors",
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
        ? "Workflow(s) démarré(s). Suivez l’exécution sur GitHub Actions."
        : anyHint?.message || "Au moins un workflow n’a pas pu être lancé.",
    },
    { status: allOk ? 202 : jobs[0]?.status || 409 },
  );
}
