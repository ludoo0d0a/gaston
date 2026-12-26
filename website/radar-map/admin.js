/**
 * Admin UI — compact M3: reload radars / recompute corridors.
 * Countries come from GET /api/admin (functions/_shared/countries.js).
 */
import { readResponseJson, responseErrorMessage } from "./lib/httpJson.js";

const statusLine = document.getElementById("statusLine");
const stats = document.getElementById("stats");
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
  if (!block?.ok) return `<li><span>${label}</span><strong>—</strong></li>`;
  const lim = block.limited ? " · échantillon" : "";
  return `<li><span>${label}</span><strong>${block.radars}</strong><em>${block.approaches} app.${lim}</em></li>`;
}

async function refreshStatus() {
  statusLine.textContent = "Chargement…";
  stats.innerHTML = "";
  try {
    const res = await fetch("/api/admin", { credentials: "same-origin" });
    const data = await readResponseJson(res);
    if (!res.ok) throw new Error(responseErrorMessage(data, res.statusText));
    if (data.actions_url) actionsLink.href = data.actions_url;
    if (data.countries?.length) {
      renderCountrySelect(data.countries, data.all);
    }
    statusLine.textContent = "Live";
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
    statusLine.textContent = err.message;
    if (!countries.length) {
      renderCountrySelect(
        [
          { code: "FR", label: "France", flag: "🇫🇷", sourceHint: "data.gouv", geofabrikRegion: "lorraine" },
          { code: "LU", label: "Luxembourg", flag: "🇱🇺", sourceHint: "PCH + OSM", geofabrikRegion: "luxembourg" },
        ],
        allOption,
      );
    }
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
  const res = await fetch("/api/admin", {
    method: "POST",
    credentials: "same-origin",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await readResponseJson(res);
  if (!data.message && !data.ok) {
    data.message = responseErrorMessage(data, `HTTP ${res.status}`);
  }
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

document.getElementById("btnOverrideSave").addEventListener("click", async () => {
  const radarId = document.getElementById("ovRadarId").value.trim();
  if (!radarId) {
    showResult({ ok: false, message: "radar_id requis", jobs: [] });
    return;
  }
  const bidir = document.getElementById("ovBidir").value;
  const directionRaw = document.getElementById("ovDirection").value.trim();
  const payload = {
    action: "set-radar-override",
    radar_id: radarId,
    disabled: document.getElementById("ovDisabled").checked,
    note: document.getElementById("ovNote").value.trim() || null,
  };
  if (bidir === "true") payload.bidirectional = true;
  else if (bidir === "false") payload.bidirectional = false;
  else payload.bidirectional = null;
  payload.direction = directionRaw === "" ? null : directionRaw;
  const data = await postAction(payload);
  if (data.ok && data.override) {
    resultState.textContent = `Override ${data.override.radar_id} enregistré`;
  }
});

document.getElementById("btnOverrideLoad").addEventListener("click", async () => {
  const radarId = document.getElementById("ovRadarId").value.trim();
  if (!radarId) {
    showResult({ ok: false, message: "radar_id requis", jobs: [] });
    return;
  }
  const data = await postAction({
    action: "get-radar-override",
    radar_id: radarId,
  });
  if (data.ok && data.override) {
    const o = data.override;
    document.getElementById("ovBidir").value =
      o.bidirectional === true ? "true" : o.bidirectional === false ? "false" : "unset";
    document.getElementById("ovDirection").value = o.direction || "";
    document.getElementById("ovDisabled").checked = Boolean(o.disabled);
    document.getElementById("ovNote").value = o.note || "";
    resultState.textContent = `Override ${o.radar_id} chargé`;
  } else if (data.ok) {
    resultState.textContent = "Aucun override";
  }
});

document.getElementById("btnOverrideDelete").addEventListener("click", async () => {
  const radarId = document.getElementById("ovRadarId").value.trim();
  if (!radarId) {
    showResult({ ok: false, message: "radar_id requis", jobs: [] });
    return;
  }
  await postAction({
    action: "delete-radar-override",
    radar_id: radarId,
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

function renderQuota(data) {
  quotaCard.classList.remove("is-warning", "is-blocked");
  if (!data?.ok) {
    quotaGauges.hidden = true;
    quotaReset.hidden = true;
    quotaHistory.hidden = true;
    const errCode =
      typeof data?.error === "string"
        ? data.error
        : data?.error?.code || "";
    quotaLine.textContent = responseErrorMessage(data, "Quota indisponible");
    if (
      errCode === "analytics_token_missing" ||
      errCode === "access_aud_missing" ||
      errCode === "access_jwt_missing" ||
      errCode === "analytics_fetch_failed" ||
      /token|permission|GraphQL|Access|AUD|503|401|502/i.test(
        quotaLine.textContent,
      )
    ) {
      quotaCard.classList.add("is-warning");
    }
    return;
  }
  const today = data.today;
  const storage = data.storage;
  const overall = [today.state, storage.state].includes("blocked")
    ? "blocked"
    : [today.state, storage.state].includes("warning")
      ? "warning"
      : "ok";
  if (overall !== "ok") quotaCard.classList.add(`is-${overall}`);
  const cached = data.cached ? " · cache" : "";
  quotaLine.textContent =
    overall === "blocked"
      ? `Bloqué — reset ${data.reset_at_paris} (Paris)${cached}`
      : overall === "warning"
        ? `Attention (≥80%) — reset ${data.reset_at_paris} (Paris)${cached}`
        : `OK — reset ${data.reset_at_paris} (Paris)${cached}`;

  quotaGauges.hidden = false;
  quotaGauges.innerHTML = [
    gaugeRow(
      "Lectures (jour)",
      `${fmtNum(today.rows_read)} / ${fmtNum(data.limits.rows_read_day)}`,
      today.rows_read_pct,
      today.state === "ok" && today.rows_read_pct >= 80 ? "warning" : today.state,
    ),
    gaugeRow(
      "Écritures (jour)",
      `${fmtNum(today.rows_written)} / ${fmtNum(data.limits.rows_written_day)}`,
      today.rows_written_pct,
      today.state === "ok" && today.rows_written_pct >= 80
        ? "warning"
        : today.state,
    ),
    gaugeRow(
      `Stockage ${storage.database_name}`,
      `${fmtBytes(storage.bytes)} / ${fmtBytes(data.limits.storage_bytes_db)}`,
      storage.pct_db,
      storage.state,
    ),
    gaugeRow(
      "Stockage compte",
      `${fmtBytes(storage.account_bytes)} / ${fmtBytes(data.limits.storage_bytes_account)}`,
      storage.pct_account,
      storage.state,
    ),
  ].join("");

  quotaReset.hidden = false;
  quotaReset.textContent = `Reset quotidien 00:00 UTC = ${data.reset_at_paris} Europe/Paris · TTL cache ${data.cache_ttl_s}s`;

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
  try {
    const res = await fetch("/api/d1-quota", { credentials: "same-origin" });
    const data = await readResponseJson(res);
    if (!data.ok && !data.message) {
      data.message = responseErrorMessage(data, `HTTP ${res.status}`);
    }
    renderQuota(data);
  } catch (err) {
    renderQuota({ ok: false, message: err.message });
  }
}

document.getElementById("btnQuotaRefresh").addEventListener("click", () => {
  void refreshQuota();
});

void refreshStatus();
void refreshQuota();
