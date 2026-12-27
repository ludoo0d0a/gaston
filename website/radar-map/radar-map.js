/**
 * Gaston radar map — calls Worker GET /v1/public/radar-map (never APP_API_KEY).
 * Normal use: pan/zoom refreshes the viewport (debounced, cancellable), up to 200.
 * Selecting a radar isolates its corridor; Esc / map click / popup close restores.
 * Dev controls (API / clé / Charger) only on localhost or ?dev=1.
 */
import { mountAppNav } from "./lib/appNav.js";
import { classifyLoadError, fetchJson } from "./lib/fetchJson.js";
import { readResponseJson, responseErrorMessage } from "./lib/httpJson.js";
import {
  clearPanel,
  renderPanelMessage,
} from "./lib/panelState.js";
import { registerAppServiceWorker } from "./lib/registerSw.js";
import { getAnyTileNear, getTile, putTile } from "./lib/tileCache.js";
import {
  mapBasemapStyle,
  resolveTheme,
} from "./lib/theme.js";

registerAppServiceWorker();

const STATUS = document.getElementById("status");
const LIST = document.getElementById("radarList");
const LIST_PANEL = document.getElementById("listPanel");
const ATTR = document.getElementById("attribution");
const LIMITED = document.getElementById("limitedNotice");
const SHEET = document.getElementById("radarSheet");
const SHEET_HANDLE = document.getElementById("sheetHandle");
const LEGEND = document.getElementById("categoryLegend");

const params = new URLSearchParams(location.search);
const hasDeepLink = params.has("lat");

const isLocalHost =
  location.hostname === "localhost" ||
  location.hostname === "127.0.0.1" ||
  location.protocol === "file:";
const devOn = params.get("dev") === "1" || isLocalHost;

const tpl = document.getElementById("mapDevControls");
const trailing = tpl?.content?.cloneNode(true);
const trailingWrap = document.createElement("div");
trailingWrap.className = "map-dev-slot";
if (trailing) trailingWrap.appendChild(trailing);
if (!devOn) trailingWrap.hidden = true;
mountAppNav({
  active: "map",
  title: "Carte",
  trailingHtml: trailingWrap.outerHTML,
});
const FORM = document.getElementById("controls");
const DEV_BOX = document.getElementById("devSettings");
if (DEV_BOX && !devOn) DEV_BOX.hidden = true;

const map = new maplibregl.Map({
  container: "map",
  style: mapBasemapStyle(resolveTheme()),
  // Deep-link stays close; otherwise start zoomed out so the viewport can hit the 200 cap.
  center: hasDeepLink
    ? [Number(params.get("lon") || 5.955), Number(params.get("lat") || 49.45)]
    : [6.1, 49.05],
  zoom: hasDeepLink ? 12.5 : 9.2,
});

map.addControl(new maplibregl.NavigationControl({ showCompass: true }), "top-left");

const geolocateCtrl = new maplibregl.GeolocateControl({
  positionOptions: { enableHighAccuracy: true },
  trackUserLocation: true,
  showUserHeading: true,
  showAccuracyCircle: true,
});
map.addControl(geolocateCtrl, "top-left");

function labelGeolocateControl() {
  const btn =
    document.querySelector(".maplibregl-ctrl-geolocate") ||
    geolocateCtrl._container?.querySelector("button");
  if (!btn) return;
  btn.setAttribute("aria-label", "Centrer sur ma position");
  btn.setAttribute("title", "Centrer sur ma position");
}
map.once("load", labelGeolocateControl);
// MapLibre may rebuild the button after first locate — keep FR labels.
geolocateCtrl.on("geolocate", labelGeolocateControl);
geolocateCtrl.on("error", () => {
  labelGeolocateControl();
  setStatus("Impossible d’obtenir la position (permission ou GPS)", true);
});

let popup = new maplibregl.Popup({ closeButton: true, maxWidth: "min(360px, 92vw)" });
let lastData = null;
let abortCtrl = null;
let debounceTimer = null;
let suppressMoveFetch = false;
let selectedId = null;
let lastResolvedTheme = resolveTheme();
let overlayHandlersBound = false;

function ensureOverlayLayers() {
  if (!map.getSource("danger-zones")) {
    map.addSource("danger-zones", { type: "geojson", data: emptyFc() });
  }
  if (!map.getSource("approaches")) {
    map.addSource("approaches", { type: "geojson", data: emptyFc() });
  }
  if (!map.getSource("radars")) {
    map.addSource("radars", { type: "geojson", data: emptyFc() });
  }
  if (!map.getLayer("danger-fill")) {
    map.addLayer({
      id: "danger-fill",
      type: "fill",
      source: "danger-zones",
      paint: { "fill-color": "#e53935", "fill-opacity": 0.2 },
    });
  }
  if (!map.getLayer("danger-outline")) {
    map.addLayer({
      id: "danger-outline",
      type: "line",
      source: "danger-zones",
      paint: {
        "line-color": "#c62828",
        "line-width": 2,
        "line-opacity": 0.85,
      },
    });
  }
  if (!map.getLayer("approach-line")) {
    map.addLayer({
      id: "approach-line",
      type: "line",
      source: "approaches",
      paint: {
        "line-color": [
          "match",
          ["get", "leg"],
          0,
          "#1e88e5",
          1,
          "#00897b",
          "#5e35b1",
        ],
        "line-width": 4,
        "line-opacity": 0.9,
      },
      layout: { "line-cap": "round", "line-join": "round" },
    });
  }
  if (!map.getLayer("radar-circle")) {
    map.addLayer({
      id: "radar-circle",
      type: "circle",
      source: "radars",
      paint: {
        "circle-radius": 7,
        "circle-color": ["coalesce", ["get", "category_color"], "#c62828"],
        "circle-opacity": 1,
        "circle-stroke-width": 2,
        "circle-stroke-color": "#fff",
      },
    });
  }
}

function bindOverlayHandlersOnce() {
  if (overlayHandlersBound) return;
  overlayHandlersBound = true;
  map.on("click", "radar-circle", (e) => {
    const f = e.features?.[0];
    if (!f) return;
    e.originalEvent?.stopPropagation?.();
    focusRadar(f.properties.id, { fly: false });
  });
  map.on("click", (e) => {
    const hits = map.queryRenderedFeatures(e.point, { layers: ["radar-circle"] });
    if (hits.length === 0) clearSelection();
  });
  map.on("mouseenter", "radar-circle", () => {
    map.getCanvas().style.cursor = "pointer";
  });
  map.on("mouseleave", "radar-circle", () => {
    map.getCanvas().style.cursor = "";
  });
  map.on("moveend", () => {
    if (suppressMoveFetch) return;
    scheduleViewportFetch();
  });
  popup.on("close", () => {
    if (selectedId) clearSelection({ keepPopup: true });
  });
}

function restoreMapDataAfterStyle() {
  if (!lastData) return;
  renderData(lastData);
  applySelectionState();
}

map.on("load", () => {
  ensureOverlayLayers();
  bindOverlayHandlersOnce();
  scheduleViewportFetch();
});

document.documentElement.addEventListener("gaston-theme", (ev) => {
  const resolved = ev.detail?.resolved || resolveTheme();
  if (resolved === lastResolvedTheme) return;
  lastResolvedTheme = resolved;
  map.setStyle(mapBasemapStyle(resolved));
  map.once("style.load", () => {
    ensureOverlayLayers();
    restoreMapDataAfterStyle();
  });
});

document.addEventListener("keydown", (ev) => {
  if (ev.key === "Escape") clearSelection();
});

function emptyFc() {
  return { type: "FeatureCollection", features: [] };
}

function circlePolygon(lon, lat, radiusM, steps = 64) {
  const coords = [];
  const latRad = (lat * Math.PI) / 180;
  const mPerDegLat = 111320;
  const mPerDegLon = 111320 * Math.cos(latRad);
  for (let i = 0; i <= steps; i++) {
    const a = (i / steps) * Math.PI * 2;
    coords.push([
      lon + (Math.cos(a) * radiusM) / mPerDegLon,
      lat + (Math.sin(a) * radiusM) / mPerDegLat,
    ]);
  }
  return coords;
}

function setStatus(msg, isError = false) {
  STATUS.textContent = msg;
  STATUS.classList.toggle("error", isError);
}

function formValues() {
  if (!FORM) {
    return {
      apiBase: "",
      webKey: "",
      lat: Number(params.get("lat") || 49.45),
      lon: Number(params.get("lon") || 5.955),
      radius: Number(params.get("radius") || params.get("radius_km") || 8),
      provider: "",
    };
  }
  const fd = new FormData(FORM);
  return {
    apiBase: String(fd.get("apiBase") || "").replace(/\/$/, ""),
    webKey: String(fd.get("webKey") || "").trim(),
    lat: Number(fd.get("lat")),
    lon: Number(fd.get("lon")),
    radius: Number(fd.get("radius")),
    provider: String(fd.get("provider") || ""),
  };
}

function radarMapUrl(apiBase, query) {
  const empty = !apiBase || apiBase === "/api";
  const url = empty
    ? new URL("/api/radar-map", window.location.origin)
    : new URL(`${apiBase.replace(/\/$/, "")}/v1/public/radar-map`);
  url.searchParams.set("lat", String(query.lat));
  url.searchParams.set("lon", String(query.lon));
  url.searchParams.set("radius_km", String(query.radius ?? 15));
  url.searchParams.set("limit", "200");
  if (query.minLat != null) {
    url.searchParams.set("min_lat", String(query.minLat));
    url.searchParams.set("max_lat", String(query.maxLat));
    url.searchParams.set("min_lon", String(query.minLon));
    url.searchParams.set("max_lon", String(query.maxLon));
  }
  if (query.provider) url.searchParams.set("provider", query.provider);
  return url;
}

function viewportQuery() {
  const b = map.getBounds();
  const c = map.getCenter();
  const { apiBase, webKey, provider } = formValues();
  const ne = b.getNorthEast();
  const sw = b.getSouthWest();
  const dLat = (ne.lat - sw.lat) / 2;
  const dLon = (ne.lng - sw.lng) / 2;
  // Pad slightly so edge radars stay in frame while panning.
  const pad = 1.08;
  const radius = Math.min(
    100,
    Math.max(3, Math.sqrt(dLat * dLat + dLon * dLon) * 111.32 * pad),
  );
  return {
    apiBase,
    webKey,
    lat: c.lat,
    lon: c.lng,
    radius,
    provider,
    minLat: sw.lat - dLat * 0.04,
    maxLat: ne.lat + dLat * 0.04,
    minLon: sw.lng - dLon * 0.04,
    maxLon: ne.lng + dLon * 0.04,
  };
}

function scheduleViewportFetch() {
  clearTimeout(debounceTimer);
  // 450ms — reduce pan/zoom refetch storms against Free D1.
  debounceTimer = setTimeout(() => {
    void fetchRadars(viewportQuery(), { fly: false });
  }, 450);
}

async function fetchRadars(query, { fly = false } = {}) {
  if (abortCtrl) abortCtrl.abort();
  abortCtrl = new AbortController();
  const timeout = setTimeout(() => abortCtrl.abort(), 12_000);
  setStatus("Chargement…");
  clearPanel(LIST_PANEL);
  const url = radarMapUrl(query.apiBase, query);
  const headers = { Accept: "application/json" };
  if (query.webKey) headers.Authorization = `Bearer ${query.webKey}`;

  let data;
  let fromCache = false;
  const versionHint =
    lastData?.meta?.dataset_version ||
    sessionStorage.getItem("gastonDatasetVersion") ||
    "";
  let responseEtag = "";
  try {
    const cached = versionHint
      ? await getTile(query.lat, query.lon, versionHint, query.provider || "")
      : await getAnyTileNear(query.lat, query.lon, query.provider || "");
    if (cached?.etag) headers["If-None-Match"] = cached.etag;
    if (cached?.data?.radars) {
      lastData = cached.data;
      renderData(cached.data);
      applySelectionState();
      setStatus(`${cached.data.meta?.count_radars ?? 0} radar(s) · cache…`);
    }

    const res = await fetch(url, {
      headers,
      credentials: "same-origin",
      signal: abortCtrl.signal,
      cache: "no-store",
    });
    responseEtag = res.headers.get("etag") || cached?.etag || "";
    if (res.status === 304 && cached?.data) {
      data = cached.data;
      fromCache = true;
    } else {
      data = await readResponseJson(res);
    }
    if (!res.ok && res.status !== 304) {
      const info = classifyLoadError(data, res.status);
      const stale =
        cached?.data ||
        lastData ||
        (await getAnyTileNear(query.lat, query.lon, query.provider || ""))
          ?.data;
      if (stale?.radars) {
        lastData = stale;
        renderData(stale);
        applySelectionState();
        setStatus(`données en cache — ${info.message}`, true);
        return;
      }
      LIST.innerHTML = "";
      setStatus(info.title, true);
      renderPanelMessage(LIST_PANEL, {
        ...info,
        retryId: "map",
      });
      return;
    }
  } catch (e) {
    if (e?.name === "AbortError") {
      const stale =
        lastData ||
        (await getAnyTileNear(query.lat, query.lon, query.provider || ""))
          ?.data;
      if (stale?.radars) {
        renderData(stale);
        applySelectionState();
        setStatus("données en cache — délai dépassé", true);
        return;
      }
      LIST.innerHTML = "";
      const info = classifyLoadError({ code: "AbortError" }, 0);
      setStatus(info.title, true);
      renderPanelMessage(LIST_PANEL, { ...info, retryId: "map" });
      return;
    }
    const stale =
      lastData ||
      (await getAnyTileNear(query.lat, query.lon, query.provider || ""))?.data;
    if (stale?.radars) {
      renderData(stale);
      applySelectionState();
      setStatus(`données en cache — ${e.message}`, true);
      return;
    }
    LIST.innerHTML = "";
    const info = classifyLoadError({ message: e.message }, 0);
    setStatus(info.title, true);
    renderPanelMessage(LIST_PANEL, { ...info, retryId: "map" });
    return;
  } finally {
    clearTimeout(timeout);
  }

  clearPanel(LIST_PANEL);
  lastData = data;
  const version = data.meta?.dataset_version || versionHint || "1";
  if (data.meta?.dataset_version) {
    sessionStorage.setItem("gastonDatasetVersion", data.meta.dataset_version);
  }
  void putTile(
    query.lat,
    query.lon,
    version,
    query.provider || "",
    responseEtag,
    data,
  );
  renderData(data);
  applySelectionState();
  if (fly) {
    suppressMoveFetch = true;
    map.flyTo({
      center: [query.lon, query.lat],
      zoom: query.radius <= 5 ? 13.5 : query.radius <= 15 ? 11.5 : 9.5,
    });
    map.once("moveend", () => {
      suppressMoveFetch = false;
      // After centering, reload the real viewport bbox (up to 200).
      scheduleViewportFetch();
    });
  }
  const nR = data.meta?.count_radars ?? 0;
  const nA = data.meta?.count_approaches ?? 0;
  let msg = `${nR} radar(s), ${nA} approche(s)`;
  if (fromCache) msg += " · données en cache";
  if (data.meta?.limited) {
    msg += ` — limités à ${data.meta.limit} / ${data.meta.total_candidates}`;
  }
  if (nR === 0) {
    const fromTiles = data.meta?.source === "r2-tiles";
    msg += fromTiles
      ? " — aucun radar dans ce cadre (tuiles R2)"
      : " — base vide (Radars seed France / Luxembourg + radar-approaches-*)";
  }
  setStatus(msg);
  if (LIMITED) {
    LIMITED.hidden = !data.meta?.limited;
    LIMITED.textContent = data.meta?.limited
      ? data.meta.note ||
        "Résultats limités à 200 radars — zoomez pour tout voir."
      : "";
  }
  ATTR.textContent = (data.meta?.attribution || []).join(" · ");
}

/** Dev « Charger » : centre sur lat/lon du formulaire puis recharge le cadre. */
async function loadMap(ev) {
  ev?.preventDefault();
  const q = formValues();
  if (!Number.isFinite(q.lat) || !Number.isFinite(q.lon)) {
    setStatus("Lat/lon invalides", true);
    return;
  }
  await fetchRadars(q, { fly: true });
}

function renderData(data) {
  const radarFeatures = [];
  const dangerFeatures = [];
  const approachFeatures = [];
  const corridors = data.danger_corridors || [];
  const radarsWithCorridor = new Set(corridors.map((c) => c.radar_id));

  for (const c of corridors) {
    if (!c.coordinates || c.coordinates.length < 4) continue;
    dangerFeatures.push({
      type: "Feature",
      id: `dz:${c.radar_id}:${c.approach_id}`,
      geometry: { type: "Polygon", coordinates: [c.coordinates] },
      properties: {
        id: c.radar_id,
        approach_id: c.approach_id,
        kind: "corridor",
        half_width_m: c.half_width_m,
      },
    });
  }

  for (const r of data.radars || []) {
    radarFeatures.push({
      type: "Feature",
      id: r.id,
      geometry: { type: "Point", coordinates: [r.lon, r.lat] },
      properties: {
        id: r.id,
        vma: r.vma,
        type: r.type,
        country: r.country,
        bidirectional: r.bidirectional,
        danger_radius_m: r.danger_radius_m,
        category_color: r.category?.color || "#c62828",
        category_id: r.category?.id || "fixe",
      },
    });
    if (!radarsWithCorridor.has(r.id)) {
      dangerFeatures.push({
        type: "Feature",
        id: `dz:${r.id}:disc`,
        geometry: {
          type: "Polygon",
          coordinates: [circlePolygon(r.lon, r.lat, r.danger_radius_m || 300)],
        },
        properties: {
          id: r.id,
          radius_m: r.danger_radius_m,
          kind: "disc_fallback",
        },
      });
    }
  }

  const byRadar = new Map();
  for (const a of data.approaches || []) {
    if (!byRadar.has(a.radar_id)) byRadar.set(a.radar_id, []);
    byRadar.get(a.radar_id).push(a);
  }
  for (const [radarId, list] of byRadar) {
    list.forEach((a, leg) => {
      approachFeatures.push({
        type: "Feature",
        id: `ap:${a.id}`,
        geometry: { type: "LineString", coordinates: a.coordinates },
        properties: {
          id: a.id,
          radar_id: radarId,
          leg,
          distance_m: a.distance_m,
          bearing: a.approach_bearing_deg,
          name: a.name || a.ref || "",
        },
      });
    });
  }

  map.getSource("radars").setData({
    type: "FeatureCollection",
    features: radarFeatures,
  });
  map.getSource("danger-zones").setData({
    type: "FeatureCollection",
    features: dangerFeatures,
  });
  map.getSource("approaches").setData({
    type: "FeatureCollection",
    features: approachFeatures,
  });

  const center = map.getCenter();
  const sorted = [...(data.radars || [])].sort(
    (a, b) =>
      haversineKm(center.lat, center.lng, a.lat, a.lon) -
      haversineKm(center.lat, center.lng, b.lat, b.lon),
  );
  renderLegend(data.meta?.category_legend, sorted);
  LIST.innerHTML = "";
  for (const r of sorted) {
    const approaches = byRadar.get(r.id) || [];
    const li = document.createElement("li");
    li.dataset.id = r.id;
    li.dataset.lat = String(r.lat);
    li.dataset.lon = String(r.lon);
    if (selectedId === r.id) li.classList.add("active");
    const props = r.props || {};
    const cat = r.category || {};
    const road =
      approaches[0]?.ref ||
      approaches[0]?.name ||
      props.tranche ||
      props.name ||
      props.num_ro_de_radar ||
      "";
    const place =
      r.address_label ||
      [r.address?.street, r.address?.city].filter(Boolean).join(", ") ||
      props.commune ||
      props.dir ||
      r.country ||
      "";
    const dirLabel = r.bidirectional
      ? "double sens"
      : approaches[0]?.approach_bearing_deg != null
        ? `${Math.round(approaches[0].approach_bearing_deg)}°`
        : props.direction || "—";
    const distKm = haversineKm(center.lat, center.lng, r.lat, r.lon);
    const distLabel =
      distKm < 1 ? `${Math.round(distKm * 1000)} m` : `${distKm.toFixed(1)} km`;
    const typeLabel = cat.label || r.type || r.kind || "radar";
    const vma = r.vma ?? props.vma ?? "?";
    const color = cat.color || "#c62828";
    const editHref =
      `/radar-edit.html?id=${encodeURIComponent(r.id)}` +
      `&lat=${encodeURIComponent(String(r.lat))}` +
      `&lon=${encodeURIComponent(String(r.lon))}`;
    const editLink = window.__gastonIsAdmin
      ? `<a class="row-edit" href="${escapeHtml(editHref)}" title="Modifier">✎</a>`
      : "";
    li.innerHTML = `
      <span class="vma-badge" title="VMA" style="--cat-color:${escapeHtml(color)}">${escapeHtml(String(vma))}</span>
      <div class="row-main">
        <div class="row-title"><i class="cat-dot" style="background:${escapeHtml(color)}"></i>${escapeHtml(typeLabel)}${road ? ` · ${escapeHtml(String(road))}` : ""}</div>
        <div class="row-meta">${escapeHtml(String(place))}${place && dirLabel ? " · " : ""}${escapeHtml(String(dirLabel))}</div>
      </div>
      ${editLink}
      <span class="row-dist">${escapeHtml(distLabel)}</span>
    `;
    li.addEventListener("click", (ev) => {
      if (ev.target.closest("a.row-edit")) return;
      if (SHEET && window.matchMedia("(max-width: 899px)").matches) {
        setSheetState("half");
      }
      focusRadar(r.id);
    });
    LIST.appendChild(li);
  }
}

function renderLegend(legend, radars) {
  if (!LEGEND) return;
  const present = new Set(
    (radars || []).map((r) => r.category?.id).filter(Boolean),
  );
  const items = (legend || []).filter((c) => present.has(c.id));
  if (items.length === 0) {
    LEGEND.hidden = true;
    LEGEND.innerHTML = "";
    return;
  }
  LEGEND.hidden = false;
  LEGEND.innerHTML = items
    .map(
      (c) =>
        `<span><i style="background:${escapeHtml(c.color)}"></i>${escapeHtml(c.label)}</span>`,
    )
    .join("");
}

function haversineKm(lat1, lon1, lat2, lon2) {
  const R = 6371;
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

const SHEET_STATES = ["peek", "half", "expanded"];
function setSheetState(state) {
  if (!SHEET || !SHEET_STATES.includes(state)) return;
  SHEET.dataset.state = state;
}

function initSheetDrag() {
  if (!SHEET || !SHEET_HANDLE) return;
  let startY = 0;
  let startState = "peek";
  const onDown = (ev) => {
    if (window.matchMedia("(min-width: 900px)").matches) return;
    startY = ev.clientY ?? ev.touches?.[0]?.clientY ?? 0;
    startState = SHEET.dataset.state || "peek";
    SHEET_HANDLE.setPointerCapture?.(ev.pointerId);
  };
  const onUp = (ev) => {
    if (window.matchMedia("(min-width: 900px)").matches) return;
    const y = ev.clientY ?? ev.changedTouches?.[0]?.clientY ?? startY;
    const dy = y - startY;
    const idx = SHEET_STATES.indexOf(startState);
    if (dy < -40) setSheetState(SHEET_STATES[Math.min(idx + 1, 2)]);
    else if (dy > 40) setSheetState(SHEET_STATES[Math.max(idx - 1, 0)]);
  };
  SHEET_HANDLE.addEventListener("pointerdown", onDown);
  SHEET_HANDLE.addEventListener("pointerup", onUp);
  SHEET_HANDLE.addEventListener("keydown", (ev) => {
    if (ev.key === "ArrowUp") {
      ev.preventDefault();
      const i = SHEET_STATES.indexOf(SHEET.dataset.state || "peek");
      setSheetState(SHEET_STATES[Math.min(i + 1, 2)]);
    } else if (ev.key === "ArrowDown") {
      ev.preventDefault();
      const i = SHEET_STATES.indexOf(SHEET.dataset.state || "peek");
      setSheetState(SHEET_STATES[Math.max(i - 1, 0)]);
    }
  });
}
initSheetDrag();

/** Isolate selected radar via layer filters (reliable on all MapLibre builds). */
function applySelectionState() {
  if (!map.getLayer("radar-circle")) return;
  if (selectedId) {
    map.setFilter("danger-fill", ["==", ["get", "id"], selectedId]);
    map.setFilter("danger-outline", ["==", ["get", "id"], selectedId]);
    map.setFilter("approach-line", ["==", ["get", "radar_id"], selectedId]);
    map.setPaintProperty("radar-circle", "circle-opacity", [
      "case",
      ["==", ["get", "id"], selectedId],
      1,
      0.22,
    ]);
    map.setPaintProperty("radar-circle", "circle-radius", [
      "case",
      ["==", ["get", "id"], selectedId],
      11,
      5,
    ]);
    map.setPaintProperty("radar-circle", "circle-color", [
      "case",
      ["==", ["get", "id"], selectedId],
      ["coalesce", ["get", "category_color"], "#b71c1c"],
      ["coalesce", ["get", "category_color"], "#c62828"],
    ]);
  } else {
    map.setFilter("danger-fill", null);
    map.setFilter("danger-outline", null);
    map.setFilter("approach-line", null);
    map.setPaintProperty("radar-circle", "circle-opacity", 1);
    map.setPaintProperty("radar-circle", "circle-radius", 7);
    map.setPaintProperty("radar-circle", "circle-color", [
      "coalesce",
      ["get", "category_color"],
      "#c62828",
    ]);
  }
  [...LIST.children].forEach((li) => {
    li.classList.toggle("active", li.dataset.id === selectedId);
  });
}

function clearSelection({ keepPopup = false } = {}) {
  selectedId = null;
  applySelectionState();
  if (!keepPopup && popup.isOpen()) popup.remove();
}

function row(label, value) {
  if (value == null || value === "") return "";
  return `<div class="pop-row"><span>${escapeHtml(label)}</span> ${escapeHtml(String(value))}</div>`;
}

function focusRadar(id, { fly = true } = {}) {
  if (!lastData) return;
  const r = (lastData.radars || []).find((x) => x.id === id);
  if (!r) return;
  selectedId = id;
  applySelectionState();
  if (fly) {
    suppressMoveFetch = true;
    map.flyTo({ center: [r.lon, r.lat], zoom: Math.max(map.getZoom(), 13.5) });
    map.once("moveend", () => {
      suppressMoveFetch = false;
    });
  }
  const approaches = (lastData.approaches || []).filter(
    (a) => a.radar_id === id,
  );
  const props = r.props || {};
  const provenance = r.provenance || props.provenance || [];
  const propSkip = new Set(["provenance", "aac_zone"]);
  const propLines = Object.entries(props)
    .filter(([k, v]) => !propSkip.has(k) && v != null && v !== "")
    .map(([k, v]) => row(k, typeof v === "object" ? JSON.stringify(v) : v))
    .join("");
  const approachHtml = approaches
    .map((a, i) => {
      const prov = (a.provenance || [])
        .map(
          (p) =>
            `${p.provider || "?"}:${p.external_id || ""}${p.dataset_version ? ` (${p.dataset_version})` : ""}`,
        )
        .join(", ");
      return (
        `<div class="pop-block"><strong>Approche ${i + 1}</strong>` +
        row("longueur", a.distance_m != null ? `${Math.round(a.distance_m)} m` : null) +
        row(
          "bearing",
          a.approach_bearing_deg != null
            ? `${Math.round(a.approach_bearing_deg)}°`
            : null,
        ) +
        row("route", a.ref || a.name) +
        row("maxspeed", a.maxspeed) +
        row("provider", a.provider) +
        row("feature", a.provider_feature_id) +
        row("dataset", a.dataset_version) +
        row("provenance", prov || null) +
        `</div>`
      );
    })
    .join("");
  const provHtml = (Array.isArray(provenance) ? provenance : [])
    .map((p) => {
      const manuel = p.provider === "manuel";
      return (
        `<div class="pop-row${manuel ? " pop-manuel" : ""}">` +
        `${escapeHtml(p.provider || "?")} · ${escapeHtml(p.external_id || "")}` +
        (manuel && p.author ? ` · ${escapeHtml(p.author)}` : "") +
        (manuel && p.note ? ` · ${escapeHtml(p.note)}` : "") +
        (p.imported_at ? ` · ${escapeHtml(p.imported_at)}` : "") +
        `</div>`
      );
    })
    .join("");

  const cat = r.category || {};
  const addr =
    r.address_label ||
    [r.address?.housenumber, r.address?.street, r.address?.postcode, r.address?.city]
      .filter(Boolean)
      .join(" ");
  const editHref =
    `/radar-edit.html?id=${encodeURIComponent(r.id)}` +
    `&lat=${encodeURIComponent(String(r.lat))}` +
    `&lon=${encodeURIComponent(String(r.lon))}`;
  const adminLink = window.__gastonIsAdmin
    ? `<div class="pop-block pop-admin"><a class="pop-edit" href="${escapeHtml(editHref)}">Modifier</a></div>`
    : "";
  popup
    .setLngLat([r.lon, r.lat])
    .setHTML(
      `<div class="pop">` +
        `<strong>${escapeHtml(cat.label || r.type || r.id)}</strong>` +
        row("code", r.type) +
        row("adresse", addr) +
        row("pays", r.country) +
        row("source", r.source) +
        row("VMA", r.vma) +
        row("lat", r.lat) +
        row("lon", r.lon) +
        row(
          "corridor",
          `${r.danger_radius_m} m${r.bidirectional ? " · double sens" : ""}`,
        ) +
        (propLines ? `<div class="pop-block"><em>Champs source</em>${propLines}</div>` : "") +
        (provHtml
          ? `<div class="pop-block"><em>Provenance</em>${provHtml}</div>`
          : "") +
        adminLink +
        (approachHtml || "<div>Pas d’approche en base</div>") +
        `<button type="button" class="pop-clear" id="popClear">Tout afficher</button>` +
        `</div>`,
    )
    .addTo(map);
  queueMicrotask(() => {
    document.getElementById("popClear")?.addEventListener("click", (ev) => {
      ev.preventDefault();
      clearSelection();
    });
  });
}

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

if (FORM) {
  FORM.addEventListener("submit", loadMap);
  if (params.has("lat")) FORM.lat.value = params.get("lat");
  if (params.has("lon")) FORM.lon.value = params.get("lon");
  if (params.has("radius") || params.has("radius_km")) {
    FORM.radius.value = params.get("radius") || params.get("radius_km");
  }
  if (params.has("api")) FORM.apiBase.value = params.get("api");
  if (!params.has("api") && isLocalHost) {
    FORM.apiBase.value = "http://127.0.0.1:8787";
  }
}

document.body.addEventListener("click", (ev) => {
  if (ev.target.closest("[data-panel-retry='map']")) {
    void fetchRadars(viewportQuery(), { fly: false });
  }
});

window.__gastonIsAdmin = false;
function injectAdminEditLinks() {
  if (!window.__gastonIsAdmin || !LIST) return;
  for (const li of LIST.querySelectorAll("li[data-id]")) {
    if (li.querySelector("a.row-edit")) continue;
    const id = li.dataset.id;
    const lat = li.dataset.lat;
    const lon = li.dataset.lon;
    if (!id || lat == null || lon == null) continue;
    const a = document.createElement("a");
    a.className = "row-edit";
    a.title = "Modifier";
    a.textContent = "✎";
    a.href =
      `/radar-edit.html?id=${encodeURIComponent(id)}` +
      `&lat=${encodeURIComponent(lat)}` +
      `&lon=${encodeURIComponent(lon)}`;
    const dist = li.querySelector(".row-dist");
    if (dist) li.insertBefore(a, dist);
    else li.appendChild(a);
  }
}
void fetchJson("/api/admin", { credentials: "same-origin", timeoutMs: 8_000 })
  .then(({ res, data }) => {
    if (res?.ok && data?.is_admin) {
      window.__gastonIsAdmin = true;
      injectAdminEditLinks();
    }
  })
  .catch(() => {});

// Deep-link: also center once; viewport fetch on map load covers the bbox.
if (hasDeepLink) {
  map.once("load", () => {
    void loadMap();
  });
}
