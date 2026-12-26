/**
 * Region / country stats from R2 tile manifest (dedicated page).
 */
import { mountAppNav } from "./lib/appNav.js";
import { classifyLoadError, fetchJson } from "./lib/fetchJson.js";
import {
  clearPanel,
  renderPanelLoading,
  renderPanelMessage,
} from "./lib/panelState.js";
import { registerAppServiceWorker } from "./lib/registerSw.js";

registerAppServiceWorker();
mountAppNav({ active: "stats", title: "Stats" });

const countrySelect = document.getElementById("countrySelect");
const countryHint = document.getElementById("countryHint");
const countryStats = document.getElementById("countryStats");
const countryPanel = document.getElementById("countryPanel");
const manifestLine = document.getElementById("manifestLine");
const manifestMeta = document.getElementById("manifestMeta");
const manifestPanel = document.getElementById("manifestPanel");
const actionsLink = document.getElementById("actionsLink");
const regionTableBody = document.getElementById("regionTableBody");
const regionCards = document.getElementById("regionCards");
const regionTableWrap = document.getElementById("regionTableWrap");
const regionSort = document.getElementById("regionSort");
const regionsPanel = document.getElementById("regionsPanel");

/** @type {{ code: string, label: string, flag: string, sourceHint?: string, geofabrikRegion?: string }[]} */
let countries = [];
let allOption = { code: "all", label: "Tous les pays", flag: "🌍" };
/** @type {object[]} */
let regionRows = [];
let isAdmin = false;
let hasManifest = false;

function selectedCountry() {
  return countrySelect.value || "all";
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
  const prev = countrySelect.value || "all";
  countrySelect.innerHTML = "";
  const allOpt = document.createElement("option");
  allOpt.value = allOption.code;
  allOpt.textContent = `${allOption.flag} ${allOption.label}`;
  countrySelect.appendChild(allOpt);
  for (const c of countries) {
    const opt = document.createElement("option");
    opt.value = c.code;
    opt.textContent = `${c.flag} ${c.label}`;
    countrySelect.appendChild(opt);
  }
  countrySelect.value = [...countrySelect.options].some((o) => o.value === prev)
    ? prev
    : "all";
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

function statusClass(s) {
  const v = String(s || "pending");
  if (v === "ok") return "is-ok";
  if (v === "failed") return "is-failed";
  if (v === "stale") return "is-stale";
  return "is-pending";
}

function fmtCountryCount(block) {
  const label = `${block?.flag || ""} ${block?.label || block?.code || "?"}`.trim();
  if (block?.radars == null && !block?.ok) {
    return `<li><span>${label}</span><strong>—</strong></li>`;
  }
  const cov = block.coverage_pct != null ? ` · ${block.coverage_pct}%` : "";
  return `<li><span>${label}</span><strong>${block.radars ?? "—"}</strong><em>${block.approaches ?? block.with_approaches ?? 0} avec zone${cov}</em></li>`;
}

function filteredRegions() {
  const code = selectedCountry();
  let rows =
    code === "all" ? [...regionRows] : regionRows.filter((r) => r.country === code);
  const sort = regionSort?.value || "region";
  rows.sort((a, b) => {
    if (sort === "radars") return (b.radars || 0) - (a.radars || 0);
    if (sort === "coverage_pct")
      return (b.coverage_pct || 0) - (a.coverage_pct || 0);
    if (sort === "status")
      return String(a.status || "").localeCompare(String(b.status || ""));
    if (sort === "last_computed_at")
      return String(b.last_computed_at || "").localeCompare(
        String(a.last_computed_at || ""),
      );
    return String(a.label || a.region).localeCompare(
      String(b.label || b.region),
    );
  });
  return rows;
}

function showRegionsEmpty(kind, title, message) {
  regionTableWrap.hidden = true;
  regionCards.hidden = true;
  regionTableBody.innerHTML = "";
  regionCards.innerHTML = "";
  renderPanelMessage(regionsPanel, {
    kind,
    title,
    message,
    retryId: "stats",
  });
}

function renderRegions() {
  if (!hasManifest) {
    showRegionsEmpty(
      "empty",
      "Statistiques pas encore générées",
      "Première génération des tuiles R2 après 01:00 (Paris), ou lancez Radar tiles (R2) depuis Admin.",
    );
    return;
  }
  clearPanel(regionsPanel);
  const rows = filteredRegions();
  if (!rows.length) {
    showRegionsEmpty(
      "empty",
      "Aucune région",
      "Aucune région pour ce filtre pays.",
    );
    return;
  }
  regionTableWrap.hidden = false;
  regionCards.hidden = false;
  regionTableBody.innerHTML = rows
    .map((r) => {
      const run = r.github_run_url
        ? `<a href="${r.github_run_url}" target="_blank" rel="noopener">run</a>`
        : "—";
      const sens = `${r.single_sens ?? 0}/${r.double_sens ?? 0}`;
      const recalc = isAdmin
        ? `<button type="button" class="m3-btn m3-btn-tonal m3-btn-sm" data-recompute-region="${r.region}">Recalculer</button>`
        : "";
      return `<tr>
        <td>${r.label || r.region}</td>
        <td>${r.radars ?? 0}</td>
        <td>${r.with_approaches ?? 0}</td>
        <td>${r.coverage_pct ?? 0}%</td>
        <td>${sens}</td>
        <td>${r.overrides ?? 0}</td>
        <td>${r.missing_address ?? 0}</td>
        <td>${fmtWhen(r.last_computed_at)} · ${run}</td>
        <td>${r.dataset_version || "—"}</td>
        <td><span class="status-pill ${statusClass(r.status)}">${r.status || "pending"}</span></td>
        <td>${recalc}</td>
      </tr>`;
    })
    .join("");

  regionCards.innerHTML = rows
    .map((r) => {
      const run = r.github_run_url
        ? `<a href="${r.github_run_url}" target="_blank" rel="noopener">GitHub run</a>`
        : "—";
      const recalc = isAdmin
        ? `<button type="button" class="m3-btn m3-btn-tonal m3-btn-sm" data-recompute-region="${r.region}">Recalculer</button>`
        : "";
      return `<article class="region-card">
        <div class="region-card-head">
          <strong>${r.label || r.region}</strong>
          <span class="status-pill ${statusClass(r.status)}">${r.status || "pending"}</span>
        </div>
        <div class="region-card-meta">
          <span>Radars <b>${r.radars ?? 0}</b></span>
          <span>Zones danger <b>${r.with_approaches ?? 0}</b> (${r.coverage_pct ?? 0}%)</span>
          <span>Sens S/D <b>${r.single_sens ?? 0}/${r.double_sens ?? 0}</b></span>
          <span>Overrides <b>${r.overrides ?? 0}</b></span>
          <span>Adr. manq. <b>${r.missing_address ?? 0}</b></span>
          <span>Calcul <b>${fmtWhen(r.last_computed_at)}</b></span>
          <span>Version <b>${r.dataset_version || "—"}</b></span>
          <span>${run}</span>
        </div>
        <div class="region-card-actions">${recalc}</div>
      </article>`;
    })
    .join("");
}

async function recomputeRegion(region) {
  const { res, data } = await fetchJson("/api/admin", {
    method: "POST",
    credentials: "same-origin",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      action: "recompute-region",
      region,
      target: "remote",
    }),
  });
  if (!data.ok) {
    const info = classifyLoadError(data, res?.status || 0);
    alert(`${info.title}\n${info.message}`);
    return;
  }
  alert(data.message || `Recalcul ${region} lancé`);
}

async function refreshStats() {
  renderPanelLoading(regionsPanel, "Chargement…");
  renderPanelLoading(countryPanel, "Chargement…");
  clearPanel(manifestPanel);
  manifestLine.textContent = "Chargement…";
  if (manifestMeta) manifestMeta.textContent = "";
  countryStats.innerHTML = "";
  regionTableWrap.hidden = true;
  regionCards.hidden = true;

  try {
    const { res, data, aborted } = await fetchJson("/api/admin", {
      credentials: "same-origin",
      timeoutMs: 12_000,
    });
    if (aborted || !res) {
      const info = classifyLoadError(
        data || { code: "AbortError" },
        0,
      );
      manifestLine.textContent = info.title;
      renderPanelMessage(manifestPanel, { ...info, retryId: "stats" });
      renderPanelMessage(countryPanel, { ...info, retryId: "stats" });
      showRegionsEmpty(info.kind, info.title, info.message);
      if (!countries.length) renderCountrySelect(fallbackCountries(), allOption);
      return;
    }
    if (!res.ok) {
      const info = classifyLoadError(data, res.status);
      manifestLine.textContent = info.title;
      renderPanelMessage(manifestPanel, { ...info, retryId: "stats" });
      renderPanelMessage(countryPanel, { ...info, retryId: "stats" });
      showRegionsEmpty(info.kind, info.title, info.message);
      if (!countries.length) renderCountrySelect(fallbackCountries(), allOption);
      return;
    }

    clearPanel(manifestPanel);
    clearPanel(countryPanel);
    if (data.actions_url) actionsLink.href = data.actions_url;
    if (data.countries?.length) {
      renderCountrySelect(data.countries, data.all);
    } else if (!countries.length) {
      renderCountrySelect(fallbackCountries(), allOption);
    }
    isAdmin = Boolean(data.is_admin);
    regionRows = data.regions || [];
    hasManifest = Boolean(data.tiles_manifest?.version);

    if (hasManifest) {
      manifestLine.textContent = `Manifeste R2 · ${data.tiles_manifest.version}`;
      if (manifestMeta) {
        const c = data.tiles_manifest.counts || {};
        manifestMeta.textContent = `Généré ${fmtWhen(data.tiles_manifest.generated_at)} · ${c.radars ?? "?"} radars · ${c.tiles ?? "?"} tuiles · 0 D1`;
      }
    } else {
      manifestLine.textContent = "Statistiques pas encore générées";
      renderPanelMessage(manifestPanel, {
        kind: "empty",
        title: "Pas de manifeste R2",
        message:
          "Première génération après 01:00 (Paris), ou workflow Radar tiles (R2) depuis Admin.",
        retryId: "stats",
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
    countryStats.innerHTML = rows.map(fmtCountryCount).join("");
    renderRegions();
  } catch (err) {
    const info = classifyLoadError(
      { message: err?.message || String(err) },
      0,
    );
    manifestLine.textContent = info.title;
    renderPanelMessage(manifestPanel, { ...info, retryId: "stats" });
    renderPanelMessage(countryPanel, { ...info, retryId: "stats" });
    showRegionsEmpty(info.kind, info.title, info.message);
    if (!countries.length) renderCountrySelect(fallbackCountries(), allOption);
  }
}

countrySelect.addEventListener("change", () => {
  syncCountryHint();
  renderRegions();
});
regionSort?.addEventListener("change", renderRegions);
document.getElementById("btnStatsRefresh")?.addEventListener("click", () => {
  void refreshStats();
});
document.body.addEventListener("click", (ev) => {
  const retry = ev.target.closest("[data-panel-retry='stats']");
  if (retry) {
    void refreshStats();
    return;
  }
  const btn = ev.target.closest("[data-recompute-region]");
  if (!btn) return;
  const region = btn.getAttribute("data-recompute-region");
  if (!region) return;
  btn.disabled = true;
  void recomputeRegion(region).finally(() => {
    btn.disabled = false;
  });
});

void refreshStats();
