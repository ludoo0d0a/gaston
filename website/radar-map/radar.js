/**
 * Dedicated Material 3 radar detail page.
 * Loads the public radar-map API around lat/lon and selects `id`.
 */
import { mountAppNav } from "./lib/appNav.js";
import { ensureDangerCorridors } from "./lib/dangerCorridor.js";
import { classifyLoadError, fetchJson } from "./lib/fetchJson.js";
import { readResponseJson } from "./lib/httpJson.js";
import {
  clearPanel,
  renderPanelLoading,
  renderPanelMessage,
} from "./lib/panelState.js";
import { registerAppServiceWorker } from "./lib/registerSw.js";

registerAppServiceWorker();
mountAppNav({ active: "map", title: "Radar" });

const params = new URLSearchParams(location.search);
const radarId = (params.get("id") || params.get("radar_id") || "").trim();
const latParam = Number(params.get("lat"));
const lonParam = Number(params.get("lon"));

const detailPanel = document.getElementById("detailPanel");
const radarPills = document.getElementById("radarPills");
const radarTitle = document.getElementById("radarTitle");
const radarSubtitle = document.getElementById("radarSubtitle");
const summaryCard = document.getElementById("summaryCard");
const summaryList = document.getElementById("summaryList");
const summaryActions = document.getElementById("summaryActions");
const approachesCard = document.getElementById("approachesCard");
const approachesList = document.getElementById("approachesList");
const provenanceCard = document.getElementById("provenanceCard");
const provenanceList = document.getElementById("provenanceList");
const rawDetails = document.getElementById("rawDetails");
const rawJson = document.getElementById("rawJson");

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function humanAddress(r) {
  if (r.address_label && !String(r.address_label).trim().startsWith("{")) {
    return r.address_label;
  }
  const a = r.address;
  if (a && typeof a === "object") {
    if (a.label && !String(a.label).trim().startsWith("{")) return a.label;
    const line = [
      [a.housenumber, a.street].filter(Boolean).join(" "),
      [a.postcode, a.city].filter(Boolean).join(" "),
    ]
      .filter(Boolean)
      .join(", ");
    if (line) return line;
  }
  const props = r.props || {};
  return [props.commune, props.dir, r.country].filter(Boolean).join(" · ");
}

function dlRow(label, value) {
  if (value == null || value === "") return "";
  return `<div class="radar-detail-row"><dt>${escapeHtml(label)}</dt><dd>${escapeHtml(String(value))}</dd></div>`;
}

function mapHref(r) {
  return `/?lat=${encodeURIComponent(String(r.lat))}&lon=${encodeURIComponent(String(r.lon))}&id=${encodeURIComponent(r.id)}`;
}

function editHref(r) {
  return (
    `/radar-edit.html?id=${encodeURIComponent(r.id)}` +
    `&lat=${encodeURIComponent(String(r.lat))}` +
    `&lon=${encodeURIComponent(String(r.lon))}`
  );
}

function corridorStatus(r, approaches, corridors) {
  const hasCorridor = (corridors || []).some((c) => c.radar_id === r.id);
  if (hasCorridor) return "Corridor le long de la route";
  if ((approaches || []).length) {
    return "Approche enregistrée — corridor non calculable (géométrie trop courte)";
  }
  return "Tracé routier non disponible pour l’instant — pin seul, sans zone";
}

function renderRadar(data, radar) {
  clearPanel(detailPanel);
  const cat = radar.category || {};
  const color = cat.color || "#c62828";
  const approaches = (data.approaches || []).filter((a) => a.radar_id === radar.id);
  const corridors = ensureDangerCorridors({
    approaches,
    danger_corridors: (data.danger_corridors || []).filter(
      (c) => c.radar_id === radar.id,
    ),
  });
  const addr = humanAddress(radar);
  const vma = radar.vma ?? radar.props?.vma;

  document.title = `Gaston — ${cat.label || radar.type || radar.id}`;
  radarTitle.textContent = cat.label || radar.type || "Radar";
  radarSubtitle.textContent = addr || radar.id;
  radarPills.innerHTML =
    `<span class="pop-pill" style="--pill-color:${escapeHtml(color)}">${escapeHtml(cat.label || radar.type || "Radar")}</span>` +
    (vma != null && vma !== ""
      ? `<span class="pop-pill pop-pill-tonal">${escapeHtml(String(vma))} km/h</span>`
      : "");

  summaryCard.hidden = false;
  summaryList.innerHTML =
    dlRow("Adresse", addr) +
    dlRow("Identifiant", radar.id) +
    dlRow("Pays", radar.country) +
    dlRow("Source", radar.source) +
    dlRow("Type", radar.type) +
    dlRow("VMA", vma != null ? `${vma} km/h` : null) +
    dlRow(
      "Coordonnées",
      `${Number(radar.lat).toFixed(5)}, ${Number(radar.lon).toFixed(5)}`,
    ) +
    dlRow(
      "Sens",
      radar.bidirectional ? "Double sens" : "Sens unique / non précisé",
    ) +
    dlRow("Zone danger", corridorStatus(radar, approaches, corridors));

  summaryActions.innerHTML =
    `<a class="m3-btn m3-btn-filled" href="${escapeHtml(mapHref(radar))}">Voir sur la carte</a>` +
    (window.__gastonIsAdmin
      ? `<a class="m3-btn m3-btn-tonal" href="${escapeHtml(editHref(radar))}">Modifier</a>`
      : "");

  approachesCard.hidden = false;
  if (!approaches.length) {
    approachesList.innerHTML =
      `<p class="m3-hint">Aucune approche en base pour ce radar.</p>`;
  } else {
    approachesList.innerHTML = approaches
      .map((a, i) => {
        const road = a.ref || a.name || "—";
        const len =
          a.distance_m != null ? `${Math.round(a.distance_m)} m` : "—";
        const bearing =
          a.approach_bearing_deg != null
            ? `${Math.round(a.approach_bearing_deg)}°`
            : a.direction || "—";
        const hasPoly = corridors.some((c) => c.approach_id === a.id);
        return `<article class="radar-approach-card">
          <header>
            <strong>Approche ${i + 1}</strong>
            <span class="status-pill ${hasPoly ? "is-ok" : "is-pending"}">${hasPoly ? "corridor" : "ligne"}</span>
          </header>
          <dl class="radar-detail-dl compact">
            ${dlRow("Longueur", len)}
            ${dlRow("Direction", bearing)}
            ${dlRow("Route", road)}
            ${dlRow("Classe", a.road_class)}
            ${dlRow("Maxspeed", a.maxspeed != null ? `${a.maxspeed} km/h` : null)}
            ${dlRow("Provider", a.provider)}
          </dl>
        </article>`;
      })
      .join("");
  }

  const provenance = Array.isArray(radar.provenance)
    ? radar.provenance
    : Array.isArray(radar.props?.provenance)
      ? radar.props.provenance
      : [];
  const geocode = radar.address || {};
  provenanceCard.hidden = false;
  const rows = [];
  for (const p of provenance) {
    const bits = [
      p.provider || "?",
      p.external_id || null,
      p.author || null,
      p.note || null,
      p.imported_at || null,
    ].filter(Boolean);
    rows.push(`<li>${escapeHtml(bits.join(" · "))}</li>`);
  }
  if (geocode.provider || geocode.geocoded_at) {
    rows.push(
      `<li>Géocodeur · ${escapeHtml(
        [geocode.provider, geocode.geocoded_at].filter(Boolean).join(" · "),
      )}</li>`,
    );
  }
  for (const a of approaches) {
    if (a.attribution) {
      rows.push(`<li>Approche · ${escapeHtml(a.attribution)}</li>`);
    }
  }
  provenanceList.innerHTML = rows.length
    ? rows.join("")
    : `<li class="m3-hint">Aucune provenance renseignée.</li>`;

  rawDetails.hidden = false;
  rawJson.textContent = JSON.stringify(
    { radar, approaches, corridors },
    null,
    2,
  );
}

async function loadDetail() {
  if (!radarId) {
    radarSubtitle.textContent = "Identifiant manquant (?id=…)";
    renderPanelMessage(detailPanel, {
      kind: "error",
      title: "Radar introuvable",
      message: "Ajoutez ?id=<radarId>&lat=…&lon=… à l’URL.",
    });
    return;
  }
  if (!Number.isFinite(latParam) || !Number.isFinite(lonParam)) {
    radarSubtitle.textContent = radarId;
    renderPanelMessage(detailPanel, {
      kind: "error",
      title: "Coordonnées manquantes",
      message: "Cette page nécessite lat et lon pour charger le radar.",
    });
    return;
  }

  renderPanelLoading(detailPanel, "Chargement du radar…");
  const url = new URL("/api/radar-map", window.location.origin);
  url.searchParams.set("lat", String(latParam));
  url.searchParams.set("lon", String(lonParam));
  url.searchParams.set("radius_km", "3");
  url.searchParams.set("limit", "50");

  try {
    const res = await fetch(url, {
      headers: { Accept: "application/json" },
      credentials: "same-origin",
      cache: "no-store",
    });
    const data = await readResponseJson(res);
    if (!res.ok) {
      const info = classifyLoadError(data, res.status);
      renderPanelMessage(detailPanel, info);
      radarSubtitle.textContent = info.title;
      return;
    }
    const radar = (data.radars || []).find((r) => r.id === radarId);
    if (!radar) {
      renderPanelMessage(detailPanel, {
        kind: "error",
        title: "Radar absent de la réponse",
        message:
          "Aucun radar avec cet id près des coordonnées fournies. Revenez à la carte et rouvrez le détail.",
      });
      radarSubtitle.textContent = radarId;
      return;
    }
    renderRadar(data, radar);
  } catch (e) {
    renderPanelMessage(detailPanel, {
      kind: "error",
      title: "Échec du chargement",
      message: e?.message || String(e),
    });
  }
}

window.__gastonIsAdmin = false;
void fetchJson("/api/admin", { credentials: "same-origin", timeoutMs: 8_000 })
  .then(({ res, data }) => {
    if (res?.ok && data?.is_admin) {
      window.__gastonIsAdmin = true;
      // Re-render actions if already loaded.
      const edit = summaryActions?.querySelector("a[href*='radar-edit']");
      if (!edit && summaryActions && !summaryCard.hidden) {
        const r = {
          id: radarId,
          lat: latParam,
          lon: lonParam,
        };
        summaryActions.insertAdjacentHTML(
          "beforeend",
          `<a class="m3-btn m3-btn-tonal" href="${escapeHtml(editHref(r))}">Modifier</a>`,
        );
      }
    }
  })
  .catch(() => {});

void loadDetail();
