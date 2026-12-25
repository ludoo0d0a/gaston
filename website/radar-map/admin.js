/**
 * Admin UI — reload radars / recompute corridors.
 */
const statusLine = document.getElementById("statusLine");
const stats = document.getElementById("stats");
const actionsLink = document.getElementById("actionsLink");
const resultCard = document.getElementById("resultCard");
const resultState = document.getElementById("resultState");
const resultJobs = document.getElementById("resultJobs");
const resultRaw = document.getElementById("resultRaw");
const confirmReset = document.getElementById("confirmReset");
const countryHelp = document.getElementById("countryHelp");

const HELP = {
  FR: "France → data.gouv (liste des radars fixes). Dédup + provenance automatiques.",
  LU: "Luxembourg → PCH / data.public.lu (CC0) + OSM en complément. Dédup + provenance automatiques.",
  all: "France et Luxembourg : les deux seeds officiels, l’un après l’autre.",
};

function selectedCountry() {
  return document.querySelector('input[name="country"]:checked')?.value || "FR";
}

function selectedReloadMode() {
  return document.querySelector('input[name="reloadMode"]:checked')?.value || "update";
}

function advanced() {
  return {
    target: document.getElementById("advTarget").value || "remote",
    region: document.getElementById("advRegion").value || "",
    overture: document.getElementById("advOverture").checked,
  };
}

function syncCountryHelp() {
  countryHelp.textContent = HELP[selectedCountry()] || HELP.FR;
}

document.querySelectorAll('input[name="country"]').forEach((el) => {
  el.addEventListener("change", syncCountryHelp);
});
syncCountryHelp();

function fmtCount(block, label) {
  if (!block?.ok) return `<li><strong>${label}</strong> — indisponible</li>`;
  const lim = block.limited
    ? ` <em>(limité ${block.radars}/${block.total_candidates})</em>`
    : "";
  return `<li><strong>${label}</strong> — ${block.radars} radar(s), ${block.approaches} approche(s)${lim}</li>`;
}

async function refreshStatus() {
  statusLine.textContent = "Chargement des compteurs…";
  stats.innerHTML = "";
  try {
    const res = await fetch("/api/admin", { credentials: "same-origin" });
    const data = await res.json();
    if (!res.ok) throw new Error(data.message || res.statusText);
    if (data.actions_url) actionsLink.href = data.actions_url;
    statusLine.textContent = "Compteurs live (API publique, hors Access Worker).";
    stats.innerHTML = [
      fmtCount(data.counts?.lorraine_overview, "Lorraine (vue large)"),
      fmtCount(data.counts?.audun, "Audun-le-Tiche"),
      fmtCount(data.counts?.esch_border, "Esch / frontière"),
    ].join("");
  } catch (err) {
    statusLine.textContent = `Impossible de lire l’état : ${err.message}`;
  }
}

function showResult(data, { running = false } = {}) {
  resultCard.hidden = false;
  resultState.textContent = running
    ? "Envoi en cours…"
    : data.message || (data.ok ? "OK" : "Échec");
  resultState.classList.toggle("is-error", !running && !data.ok);
  resultState.classList.toggle("is-ok", !running && data.ok);
  resultJobs.innerHTML = "";
  for (const job of data.jobs || []) {
    const li = document.createElement("li");
    const link = job.runs_url
      ? `<a href="${job.runs_url}" target="_blank" rel="noopener">voir les runs</a>`
      : "";
    const hint = job.hint
      ? `<code class="admin-hint">${job.hint}</code>`
      : "";
    li.innerHTML = `<strong>${job.name || job.workflow}</strong> — ${
      job.ok ? "démarré" : job.error || "échec"
    } ${link}${hint}`;
    resultJobs.appendChild(li);
  }
  if (!data.ok && data.jobs?.some((j) => j.hint)) {
    resultRaw.hidden = false;
    resultRaw.textContent = JSON.stringify(data, null, 2);
  } else {
    resultRaw.hidden = true;
  }
}

async function postAction(payload) {
  showResult({ ok: true, message: "Envoi en cours…", jobs: [] }, { running: true });
  const res = await fetch("/api/admin", {
    method: "POST",
    credentials: "same-origin",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await res.json().catch(async () => ({
    ok: false,
    message: await res.text(),
  }));
  showResult(data);
  return data;
}

async function confirmIfReset() {
  if (selectedReloadMode() !== "reset") return true;
  confirmReset.returnValue = "";
  confirmReset.showModal();
  return await new Promise((resolve) => {
    confirmReset.addEventListener(
      "close",
      () => resolve(confirmReset.returnValue === "ok"),
      { once: true },
    );
  });
}

document.getElementById("btnReload").addEventListener("click", async () => {
  if (!(await confirmIfReset())) return;
  const adv = advanced();
  await postAction({
    action: "reload-radars",
    country: selectedCountry(),
    reset: selectedReloadMode() === "reset",
    target: adv.target,
  });
});

document.getElementById("btnCorridors").addEventListener("click", async () => {
  const adv = advanced();
  await postAction({
    action: "recompute-corridors",
    country: selectedCountry(),
    target: adv.target,
    region: adv.region || undefined,
    overture: adv.overture,
  });
});

void refreshStatus();
