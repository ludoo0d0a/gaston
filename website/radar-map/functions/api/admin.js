/**
 * Dispatch radar ingest workflows. Access email gate (writes).
 * france-radars → Radars seed France; luxembourg-radars → Radars seed Luxembourg.
 *
 * Pages secret (optional): GITHUB_DISPATCH_TOKEN with actions:write.
 * Without it the response names the exact gh command.
 */
const REF = "cursor/radar-road-geometry-api-7005";
const ADMIN = "ludovic.valente@gmail.com";

const JOBS = {
  "france-radars": {
    file: "radars-seed-france.yml",
    name: "Radars seed France",
    inputs: (body) => ({ target: body.target === "local" ? "local" : "remote" }),
  },
  "luxembourg-radars": {
    file: "radars-seed-luxembourg.yml",
    name: "Radars seed Luxembourg",
    inputs: (body) => ({ target: body.target === "local" ? "local" : "remote" }),
  },
  osm: {
    file: "radar-approaches-osm.yml",
    name: "Radar approaches (OSM)",
    inputs: (body) => ({
      region: body.region || "lorraine",
      target: body.target === "local" ? "local" : "remote",
      fixture: "false",
      limit: "",
    }),
  },
  overture: {
    file: "radar-approaches-overture.yml",
    name: "Radar approaches (Overture)",
    inputs: (body) => ({
      region: body.region || "lorraine",
      target: body.target === "local" ? "local" : "remote",
      fixture: "false",
      limit: "",
      release: "2026-12-16.0",
    }),
  },
};

function ghHint(job, inputs) {
  const flags = Object.entries(inputs)
    .map(([k, v]) => `-f ${k}=${v}`)
    .join(" ");
  return `gh workflow run "${job.name}" ${flags} --ref ${REF}`;
}

export async function onRequestPost(context) {
  const email = (
    context.request.headers.get("Cf-Access-Authenticated-User-Email") || ""
  ).toLowerCase();
  if (email !== ADMIN) {
    return Response.json(
      { error: "reserved_admin", message: "Import réservé à l’admin Access." },
      { status: 403 },
    );
  }
  let body = {};
  try {
    body = await context.request.json();
  } catch {
    body = {};
  }
  const job = JOBS[body.provider];
  if (!job) {
    return Response.json(
      { error: "unknown_provider", providers: Object.keys(JOBS) },
      { status: 400 },
    );
  }
  const inputs = job.inputs(body);
  const token = context.env.GITHUB_DISPATCH_TOKEN;
  if (!token) {
    return Response.json(
      {
        error: "dispatch_token_missing",
        workflow: job.file,
        name: job.name,
        hint: ghHint(job, inputs),
        message:
          "Secret Pages GITHUB_DISPATCH_TOKEN absent. Les seeds France / Luxembourg se lancent aussi au push de la branche (radars-seed-*.yml).",
      },
      { status: 409 },
    );
  }
  const res = await fetch(
    `https://api.github.com/repos/ludoo0d0a/gaston/actions/workflows/${job.file}/dispatches`,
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
  return new Response(
    JSON.stringify({
      ok: res.ok,
      status: res.status,
      workflow: job.file,
      name: job.name,
      inputs,
      github: text.slice(0, 500),
    }),
    {
      status: res.ok ? 202 : res.status,
      headers: { "content-type": "application/json; charset=utf-8" },
    },
  );
}
