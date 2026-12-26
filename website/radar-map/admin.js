/**
 * Admin UI — compact M3: reload radars / recompute corridors / quotas.
 * Region stats live on /stats.html.
 */
import { mountAppNav } from "./lib/appNav.js";
import { classifyLoadError, fetchJson } from "./lib/fetchJson.js";
import {
  clearPanel,
  renderPanelLoading,
  renderPanelMessage,
} from "./lib/panelState.js";
import { responseErrorMessage } from "./lib/httpJson.js";
import { registerAppServiceWorker } from "./lib/registerSw.js";

registerAppServiceWorker();
mountAppNav({ active: "admin", title: "Admin" });

const statusLine = document.getElementById("statusLine");
const statusPanel = document.getElementById("statusPanel");
const stats = document.getElementById("stats");
const manifestMeta = document.getElementById("manifestMeta");
const actionsLink = document.getElementById("actionsLink");
const countrySelect = document.getElementById("countrySelect");
const countryHint = document.getElementById("countryHint");
const resultCard = document.getElementById("resultCard");
const resultState = document.getElementById("resultState");
const resultJobs = document.getElementById("resultJobs");
const resultRaw = document.getElementById("resultRaw");
const confirmReset = document.getElementById("confirmReset");
const quotaCard = document.getElementById("quotaCard");
const quotaLine = document.getElementById("quotaLine");
const quotaPanel = document.getElementById("quotaPanel");
const quotaGauges = document.getElementById("quotaGauges");
const quotaReset = document.getElementById("quotaReset");
const quotaHistory = document.getElementById("quotaHistory");

/** @type {{ code: string, label: string, flag: string, sourceHint?: string, geofabrikRegion?: string }[]} */
let countries = [];
let allOption = { code: "all", label: "Tous les pays", flag: "🌍" };

function selectedCountry() {
  return countrySelect.value || "FR";
}

function selectedReloadMode() {
  return document.querySelector('input[name="reloadMode"]:checked')?.value || "update";
}

function advanced() {
  return {
    target: document.getElementById("advTarget").value || "remote",
    overture: document.getElementById("advOverture").checked,
  };
}

function fallbackCountries() {
  return [
    {
      code: "FR",
      label: "France",
      flag: "🇫🇷",
      sourceHint: "data.gouv",
      geofabrikRegion: "lorraine",
    },
    {
      code: "LU",
      label: "Luxembourg",
      flag: "🇱🇺",
      sourceHint: "PCH + OSM",
      geofabrikRegion: "luxembourg",
    },
  ];
}

function renderCountrySelect(list, all) {
  countries = list;
  allOption = all || allOption;
  const prev = countrySelect.value || "FR";
  countrySelect.innerHTML = "";
  for (const c of countries) {
    const opt = document.createElement("option");
    opt.value = c.code;
    opt.textContent = `${c.flag} ${c.label}`;
    countrySelect.appendChild(opt);
  }
  const allOpt = document.createElement("option");
  allOpt.value = allOption.code;
  allOpt.textContent = `${allOption.flag} ${allOption.label}`;
  countrySelect.appendChild(allOpt);
  countrySelect.value = [...countrySelect.options].some((o) => o.value === prev)
    ? prev
    : countries[0]?.code || "all";
  syncCountryHint();
}

function syncCountryHint() {
  const code = selectedCountry();
  if (code === "all") {
    countryHint.textContent = countries.map((c) => c.code).join(" + ");
    return;
  }
  const c = countries.find((x) => x.code === code);
  countryHint.textContent = c?.sourceHint
    ? `${c.sourceHint} · ${c.geofabrikRegion || ""}`.replace(/ · $/, "")
    : "";
}

countrySelect.addEventListener("change", syncCountryHint);

function fmtCountryCount(block) {
  const label = `${block?.flag || ""} ${block?.label || block?.code || "?"}`.trim();
  if (!block?.ok && block?.radars == null) {
    return `<li><span>${label}</span><strong>—</strong></li>`;
  }
  const cov = block.coverage_pct != null ? ` · ${block.coverage_pct}%` : "";
  const lim = block.limited ? " · échantillon" : "";
  const src = block.source === "r2-manifest" ? "" : lim;
  return `<li><span>${label}</span><strong>${block.radars ?? "—"}</strong><em>${block.approaches ?? 0} avec zone${cov}${src}</em></li>`;
}

function fmtWhen(iso) {
  if (!iso) return "—";
  try {
    return new Intl.DateTimeFormat("fr-FR", {
      dateStyle: "short",
      timeStyle: "short",
      timeZone: "Europe/Paris",
    }).format(new Date(iso));
  } catch {
    return String(iso).slice(0, 16);
  }
}

async function refreshStatus() {
  statusLine.textContent = "Chargement…";
  stats.innerHTML = "";
  if (manifestMeta) manifestMeta.textContent = "";
  renderPanelLoading(statusPanel, "Chargement…");
  try {
    const { res, data, aborted } = await fetchJson("/api/admin", {
      credentials: "same-origin",
      timeoutMs: 12_000,
    });
    if (aborted || !res) {
      const info = classifyLoadError(data || { code: "AbortError" }, 0);
      statusLine.textContent = info.title;
      renderPanelMessage(statusPanel, { ...info, retryId: "status" });
      if (!countries.length) renderCountrySelect(fallbackCountries(), allOption);
      return;
    }
    if (!res.ok) {
      const info = classifyLoadError(data, res.status);
      statusLine.textContent = info.title;
      renderPanelMessage(statusPanel, { ...info, retryId: "status" });
      if (!countries.length) renderCountrySelect(fallbackCountries(), allOption);
      return;
    }
    clearPanel(statusPanel);
    if (data.actions_url) actionsLink.href = data.actions_url;
    if (data.countries?.length) {
      renderCountrySelect(data.countries, data.all);
    }
    if (data.tiles_manifest?.version) {
      statusLine.textContent = `Manifeste R2 · ${data.tiles_manifest.version}`;
      if (manifestMeta) {
        const c = data.tiles_manifest.counts || {};
        manifestMeta.textContent = `Généré ${fmtWhen(data.tiles_manifest.generated_at)} · ${c.radars ?? "?"} radars · ${c.tiles ?? "?"} tuiles · 0 D1`;
      }
    } else {
      statusLine.textContent = "Statistiques pas encore générées";
      renderPanelMessage(statusPanel, {
        kind: "empty",
        title: "Pas de manifeste R2",
        message:
          "Première génération après 01:00 (Paris). Voir Stats pour le détail par région.",
        retryId: "status",
      });
    }
    const rows = data.counts_by_country?.length
      ? data.counts_by_country
      : (data.countries || []).map((c) => ({
          ok: false,
          code: c.code,
          label: c.label,
          flag: c.flag,
        }));
    stats.innerHTML = rows.map(fmtCountryCount).join("");
  } catch (err) {
    const info = classifyLoadError({ message: err?.message || String(err) }, 0);
    statusLine.textContent = info.title;
    renderPanelMessage(statusPanel, { ...info, retryId: "status" });
    if (!countries.length) renderCountrySelect(fallbackCountries(), allOption);
  }
}

function showResult(data, { running = false } = {}) {
  resultCard.hidden = false;
  resultState.textContent = running
    ? "Envoi…"
    : data.message || (data.ok ? "OK" : "Échec");
  resultState.classList.toggle("is-error", !running && !data.ok);
  resultState.classList.toggle("is-ok", !running && data.ok);
  resultJobs.innerHTML = "";
  for (const job of data.jobs || []) {
    const li = document.createElement("li");
    const link = job.runs_url
      ? `<a href="${job.runs_url}" target="_blank" rel="noopener">run</a>`
      : "";
    const hint = job.hint ? `<code class="admin-hint">${job.hint}</code>` : "";
    li.innerHTML = `<strong>${job.name || job.workflow}</strong> — ${
      job.ok ? "ok" : job.error || "échec"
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
  showResult({ ok: true, message: "Envoi…", jobs: [] }, { running: true });
  try {
    const { res, data, aborted } = await fetchJson("/api/admin", {
      method: "POST",
      credentials: "same-origin",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(payload),
      timeoutMs: 20_000,
    });
    if (aborted) {
      showResult({
        ok: false,
        message: "Délai dépassé — action peut-être déjà lancée côté GitHub.",
        jobs: [],
      });
      return { ok: false };
    }
    if (!data.message && !data.ok) {
      data.message = responseErrorMessage(data, `HTTP ${res?.status || "?"}`);
    }
    showResult(data);
    return data;
  } catch (err) {
    showResult({
      ok: false,
      message: err?.message || String(err),
      jobs: [],
    });
    return { ok: false };
  }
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
    overture: adv.overture,
  });
});

document.getElementById("btnGeocode").addEventListener("click", async () => {
  const adv = advanced();
  await postAction({
    action: "complete-addresses",
    country: selectedCountry(),
    target: adv.target,
  });
});

function fmtNum(n) {
  return new Intl.NumberFormat("fr-FR").format(Math.round(n || 0));
}

function fmtBytes(n) {
  const mb = (n || 0) / (1024 * 1024);
  if (mb >= 1024) return `${(mb / 1024).toFixed(2)} Go`;
  return `${mb.toFixed(1)} Mo`;
}

function gaugeRow(label, usedLabel, pct, state) {
  const w = Math.min(100, Math.max(0, pct || 0));
  return `<div class="quota-row is-${state || "ok"}">
    <div class="quota-row-meta"><span>${label}</span><strong>${usedLabel} · ${pct}%</strong></div>
    <div class="quota-bar" role="progressbar" aria-valuenow="${w}" aria-valuemin="0" aria-valuemax="100"><i style="width:${w}%"></i></div>
  </div>`;
}

function renderQuota(data, status = 0) {
  quotaCard.classList.remove("is-warning", "is-blocked");
  quotaGauges.hidden = true;
  quotaReset.hidden = true;
  quotaHistory.hidden = true;
  if (!data?.ok) {
    const info = classifyLoadError(data, status);
    quotaLine.textContent = info.title;
    renderPanelMessage(quotaPanel, { ...info, retryId: "quota" });
    if (info.kind === "d1_quota" || info.kind === "auth" || info.kind === "timeout") {
      quotaCard.classList.add("is-warning");
    }
    return;
  }
  clearPanel(quotaPanel);
  const today = data.today;
  const storage = data.storage;
  const r2 = data.r2 || {
    class_a: 0,
    class_b: 0,
    class_a_pct: 0,
    class_b_pct: 0,
    storage_bytes: 0,
    storage_pct: 0,
    state: "ok",
  };
  const overall = [today.state, storage.state, r2.state].includes("blocked")
    ? "blocked"
    : [today.state, storage.state, r2.state].includes("warning")
      ? "warning"
      : "ok";
  if (overall !== "ok") quotaCard.classList.add(`is-${overall}`);
  const cached = data.cached ? " · cache" : "";
  const warn =
    Array.isArray(data.warnings) && data.warnings.length
      ? ` · ${data.warnings.length} partial`
      : "";
  quotaLine.textContent =
    overall === "blocked"
      ? `Bloqué — reset D1 ${data.reset_at_paris} (Paris)${cached}${warn}`
      : overall === "warning"
        ? `Attention (≥80%) — reset D1 ${data.reset_at_paris} (Paris)${cached}${warn}`
        : `OK — reset D1 ${data.reset_at_paris} (Paris)${cached}${warn}`;

  quotaGauges.hidden = false;
  const lim = data.limits || {};
  quotaGauges.innerHTML = [
    gaugeRow(
      "D1 lectures (jour)",
      `${fmtNum(today.rows_read)} / ${fmtNum(lim.rows_read_day)}`,
      today.rows_read_pct,
      today.state === "ok" && today.rows_read_pct >= 80 ? "warning" : today.state,
    ),
    gaugeRow(
      "D1 écritures (jour)",
      `${fmtNum(today.rows_written)} / ${fmtNum(lim.rows_written_day)}`,
      today.rows_written_pct,
      today.state === "ok" && today.rows_written_pct >= 80
        ? "warning"
        : today.state,
    ),
    gaugeRow(
      `D1 stockage ${storage.database_name}`,
      `${fmtBytes(storage.bytes)} / ${fmtBytes(lim.storage_bytes_db)}`,
      storage.pct_db,
      storage.state,
    ),
    gaugeRow(
      "R2 Class A (mois)",
      `${fmtNum(r2.class_a)} / ${fmtNum(lim.r2_class_a_month || 1_000_000)}`,
      r2.class_a_pct,
      r2.state,
    ),
    gaugeRow(
      "R2 Class B (mois)",
      `${fmtNum(r2.class_b)} / ${fmtNum(lim.r2_class_b_month || 10_000_000)}`,
      r2.class_b_pct,
      r2.state,
    ),
    gaugeRow(
      "R2 stockage",
      `${fmtBytes(r2.storage_bytes)} / ${fmtBytes(lim.r2_storage_bytes || 10 * 1024 * 1024 * 1024)}`,
      r2.storage_pct,
      r2.state,
    ),
  ].join("");

  quotaReset.hidden = false;
  quotaReset.textContent = `Reset D1 00:00 UTC = ${data.reset_at_paris} Europe/Paris · R2 = mois civil · TTL cache ${data.cache_ttl_s}s`;

  const hist = data.history || [];
  quotaHistory.hidden = hist.length === 0;
  quotaHistory.innerHTML = hist
    .map((d) => {
      const h = Math.min(100, d.rows_read_pct || 0);
      const label = d.date.slice(5).replace("-", "/");
      return `<div class="quota-hist-day is-${d.state}" title="${d.date}: ${fmtNum(d.rows_read)} reads (${d.rows_read_pct}%)">
        <div class="quota-hist-bar"><i style="height:${h}%"></i></div>
        <span class="quota-hist-label">${label}</span>
      </div>`;
    })
    .join("");
}

async function refreshQuota() {
  quotaLine.textContent = "Chargement…";
  renderPanelLoading(quotaPanel, "Chargement…");
  quotaGauges.hidden = true;
  try {
    const { res, data, aborted } = await fetchJson("/api/d1-quota", {
      credentials: "same-origin",
      timeoutMs: 12_000,
    });
    if (aborted || !res) {
      renderQuota(data || { ok: false, code: "AbortError" }, 0);
      return;
    }
    if (!data.ok && !data.message) {
      data.message = responseErrorMessage(data, `HTTP ${res.status}`);
    }
    renderQuota(data, res.status);
  } catch (err) {
    renderQuota({ ok: false, message: err.message }, 0);
  }
}

document.getElementById("btnQuotaRefresh").addEventListener("click", () => {
  void refreshQuota();
});

document.body.addEventListener("click", (ev) => {
  const retry = ev.target.closest("[data-panel-retry]");
  if (!retry) return;
  const id = retry.getAttribute("data-panel-retry");
  if (id === "status") void refreshStatus();
  if (id === "quota") void refreshQuota();
});

void refreshStatus();
void refreshQuota();
