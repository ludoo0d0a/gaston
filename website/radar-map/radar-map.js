/**
 * Gaston radar map — calls Worker GET /v1/public/radar-map (never APP_API_KEY).
 * Pan/zoom uses smart upsert (GAS-23): keep in-bounds radars, add newly visible
 * ones, prune only those outside padded bounds. API still caps at 200/request;
 * the client merges samples so visible markers do not swap/blink.
 * Selecting a radar isolates its corridor; Esc / map click / popup close restores.
 * Dev controls (API / clé / Charger) only on localhost or ?dev=1.
 */
import { mountAppNav } from "./lib/appNav.js";
import { classifyLoadError, fetchJson } from "./lib/fetchJson.js";
import { readResponseJson } from "./lib/httpJson.js";
import {
  clearPanel,
  renderPanelMessage,
} from "./lib/panelState.js";
import {
  beginRequest,
  createRadarViewportStore,
  markAreaFailed,
  padBounds,
  pruneOutsideBounds,
  resetForProvider,
  shouldFetchViewport,
  storeSnapshot,
  upsertPayload,
} from "./lib/radarViewportStore.js";
import { registerAppServiceWorker } from "./lib/registerSw.js";
import { getAnyTileNear, getTile, putTile } from "./lib/tileCache.js";
import {
  mapBasemapStyle,
  resolveTheme,
} from "./lib/theme.js";

registerAppServiceWorker();

const LIST = document.getElementById("radarList");
const LIST_PANEL = document.getElementById("listPanel");
const ATTR = document.getElementById("attribution");
const LIMITED = document.getElementById("limitedNotice");
const SHEET = document.getElementById("radarSheet");
const SHEET_HANDLE = document.getElementById("sheetHandle");

const params = new URLSearchParams(location.search);
const hasDeepLink = params.has("lat") || params.has("lon");
const hasRadarDeepLink = params.has("id") || params.has("radar_id");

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
  drawerTopHtml: `
    <div class="nav-map-summary" aria-live="polite">
      <p class="nav-map-summary-title">Cadre carte</p>
      <p class="sheet-status" id="status">Prêt — déplacez la carte.</p>
      <div class="sheet-legend" id="categoryLegend" hidden></div>
    </div>
  `,
});

const STATUS_NODES = [
  document.getElementById("status"),
  document.getElementById("statusDesktop"),
].filter(Boolean);
const LEGEND_NODES = [
  document.getElementById("categoryLegend"),
  document.getElementById("categoryLegendDesktop"),
].filter(Boolean);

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

let popup = new maplibregl.Popup({
  closeButton: true,
  maxWidth: "min(300px, 88vw)",
  className: "radar-popup",
  offset: 14,
});
/** @type {ReturnType<typeof storeSnapshot>|null} */
let lastData = null;
const viewportStore = createRadarViewportStore();
let abortCtrl = null;
let debounceTimer = null;
let suppressMoveFetch = false;
let selectedId = null;
let lastResolvedTheme = resolveTheme();
let overlayHandlersBound = false;
/** True once the user pans/zooms — GPS auto-center must not override. */
let userMovedMap = false;
let gpsCentered = false;

function queryBounds(query) {
  if (
    query.minLat != null &&
    query.maxLat != null &&
    query.minLon != null &&
    query.maxLon != null
  ) {
    return {
      minLat: query.minLat,
      maxLat: query.maxLat,
      minLon: query.minLon,
      maxLon: query.maxLon,
    };
  }
  // Radius-only (dev form): approximate square bbox.
  const d = (query.radius || 8) / 111.32;
  return {
    minLat: query.lat - d,
    maxLat: query.lat + d,
    minLon: query.lon - d,
    maxLon: query.lon + d,
  };
}

function publishStore(bounds) {
  lastData = storeSnapshot(viewportStore, bounds ? padBounds(bounds) : undefined);
  renderData(lastData);
  applySelectionState();
  return lastData;
}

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
      paint: {
        "fill-color": ["coalesce", ["get", "category_color"], "#e53935"],
        "fill-opacity": 0.22,
      },
    });
  }
  if (!map.getLayer("danger-outline")) {
    map.addLayer({
      id: "danger-outline",
      type: "line",
      source: "danger-zones",
      paint: {
        "line-color": ["coalesce", ["get", "category_color"], "#c62828"],
        "line-width": 2,
        "line-opacity": 0.9,
      },
    });
  }
  if (!map.getLayer("approach-line")) {
    map.addLayer({
      id: "approach-line",
      type: "line",
      source: "approaches",
      paint: {
        "line-color": ["coalesce", ["get", "category_color"], "#c62828"],
        "line-width": 4,
        "line-opacity": 0.92,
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
  for (const el of STATUS_NODES) {
    el.textContent = msg;
    el.classList.toggle("error", isError);
  }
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
    const q = viewportQuery();
    const bounds = queryBounds(q);
    // Zoom-in onto a fully loaded (non-limited) area: prune only, no API call.
    if (!shouldFetchViewport(viewportStore, bounds, q.provider || "")) {
      pruneOutsideBounds(viewportStore, padBounds(bounds));
      const snap = publishStore(bounds);
      updateStatusFromSnapshot(snap, { fromCache: true, skippedFetch: true });
      return;
    }
    void fetchRadars(q, { fly: false });
  }, 450);
}

function updateStatusFromSnapshot(
  snap,
  { fromCache = false, skippedFetch = false, errorSuffix = "" } = {},
) {
  const nR = snap?.meta?.count_radars ?? snap?.radars?.length ?? 0;
  const nA = snap?.meta?.count_approaches ?? snap?.approaches?.length ?? 0;
  let msg = `${nR} radar(s), ${nA} approche(s)`;
  if (skippedFetch) msg += " · zone déjà chargée";
  else if (fromCache) msg += " · données en cache";
  if (snap?.meta?.limited) {
    msg += ` — échantillon stable (≤${snap.meta.limit || 200}`;
    if (snap.meta.total_candidates) {
      msg += ` / ${snap.meta.total_candidates}`;
    }
    msg += ")";
  }
  if (nR === 0 && !errorSuffix) {
    const fromTiles = snap?.meta?.source === "r2-tiles";
    msg += fromTiles
      ? " — aucun radar dans ce cadre (tuiles R2)"
      : " — base vide (Radars seed France / Luxembourg + radar-approaches-*)";
  }
  if (errorSuffix) msg = `${msg} — ${errorSuffix}`;
  setStatus(msg, Boolean(errorSuffix));
  if (LIMITED) {
    LIMITED.hidden = !snap?.meta?.limited;
    LIMITED.textContent = snap?.meta?.limited
      ? snap.meta.note ||
        "Zone dense : jusqu’à 200 radars par requête — les radars déjà affichés restent stables ; zoomez pour densifier."
      : "";
  }
  if (ATTR) {
    ATTR.textContent = (snap?.meta?.attribution || []).join(" · ");
  }
}

async function fetchRadars(query, { fly = false } = {}) {
  const bounds = queryBounds(query);
  const provider = query.provider || "";

  if ((viewportStore.provider || "") !== provider) {
    resetForProvider(viewportStore, provider);
    lastData = null;
  }

  const generation = beginRequest(viewportStore);
  if (abortCtrl) abortCtrl.abort();
  abortCtrl = new AbortController();
  const requestAbort = abortCtrl;
  const timeout = setTimeout(() => requestAbort.abort(), 12_000);
  setStatus(viewportStore.radars.size ? "Mise à jour…" : "Chargement…");
  clearPanel(LIST_PANEL);
  const url = radarMapUrl(query.apiBase, query);
  const headers = { Accept: "application/json" };
  if (query.webKey) headers.Authorization = `Bearer ${query.webKey}`;

  let data;
  let fromCache = false;
  const versionHint =
    viewportStore.meta?.dataset_version ||
    lastData?.meta?.dataset_version ||
    sessionStorage.getItem("gastonDatasetVersion") ||
    "";
  let responseEtag = "";
  try {
    const cached = versionHint
      ? await getTile(query.lat, query.lon, versionHint, provider)
      : await getAnyTileNear(query.lat, query.lon, provider);
    if (cached?.etag) headers["If-None-Match"] = cached.etag;
    // Warm the store from cache without wiping existing in-bounds radars.
    if (cached?.data?.radars && generation === viewportStore.generation) {
      upsertPayload(viewportStore, cached.data, {
        generation,
        bounds,
        provider,
        markLoaded: false,
      });
      const warm = publishStore(bounds);
      setStatus(`${warm.meta?.count_radars ?? 0} radar(s) · cache…`);
    }

    const res = await fetch(url, {
      headers,
      credentials: "same-origin",
      signal: requestAbort.signal,
      cache: "no-store",
    });
    // A newer pan/zoom started — drop this response entirely.
    if (generation !== viewportStore.generation) return;

    responseEtag = res.headers.get("etag") || cached?.etag || "";
    if (res.status === 304 && cached?.data) {
      data = cached.data;
      fromCache = true;
    } else {
      data = await readResponseJson(res);
    }
    if (generation !== viewportStore.generation) return;

    if (!res.ok && res.status !== 304) {
      const info = classifyLoadError(data, res.status);
      markAreaFailed(viewportStore, bounds, provider, generation);
      if (viewportStore.radars.size > 0) {
        const snap = publishStore(bounds);
        updateStatusFromSnapshot(snap, {
          fromCache: true,
          errorSuffix: info.message,
        });
        return;
      }
      const stale = cached?.data;
      if (stale?.radars) {
        upsertPayload(viewportStore, stale, {
          generation,
          bounds,
          provider,
          markLoaded: false,
        });
        const snap = publishStore(bounds);
        updateStatusFromSnapshot(snap, {
          fromCache: true,
          errorSuffix: info.message,
        });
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
    // Aborted because a newer request replaced us — leave the store alone.
    if (e?.name === "AbortError") {
      if (generation !== viewportStore.generation) return;
      // Real timeout of the current generation.
      markAreaFailed(viewportStore, bounds, provider, generation);
      if (viewportStore.radars.size > 0) {
        const snap = publishStore(bounds);
        updateStatusFromSnapshot(snap, {
          fromCache: true,
          errorSuffix: "délai dépassé",
        });
        return;
      }
      LIST.innerHTML = "";
      const info = classifyLoadError({ code: "AbortError" }, 0);
      setStatus(info.title, true);
      renderPanelMessage(LIST_PANEL, { ...info, retryId: "map" });
      return;
    }
    if (generation !== viewportStore.generation) return;
    markAreaFailed(viewportStore, bounds, provider, generation);
    if (viewportStore.radars.size > 0) {
      const snap = publishStore(bounds);
      updateStatusFromSnapshot(snap, {
        fromCache: true,
        errorSuffix: e.message,
      });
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

  if (generation !== viewportStore.generation) return;

  clearPanel(LIST_PANEL);
  upsertPayload(viewportStore, data, {
    generation,
    bounds,
    provider,
    markLoaded: true,
  });
  const snap = publishStore(bounds);
  const version = data.meta?.dataset_version || versionHint || "1";
  if (data.meta?.dataset_version) {
    sessionStorage.setItem("gastonDatasetVersion", data.meta.dataset_version);
  }
  void putTile(
    query.lat,
    query.lon,
    version,
    provider,
    responseEtag,
    data,
  );
  if (fly) {
    suppressMoveFetch = true;
    map.flyTo({
      center: [query.lon, query.lat],
      zoom: query.radius <= 5 ? 13.5 : query.radius <= 15 ? 11.5 : 9.5,
    });
    map.once("moveend", () => {
      suppressMoveFetch = false;
      // After centering, reload the real viewport bbox (upsert merge).
      scheduleViewportFetch();
    });
  }
  updateStatusFromSnapshot(snap, { fromCache });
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

function radarCategoryColor(r) {
  return r?.category?.color || "#c62828";
}

function renderData(data) {
  const radarFeatures = [];
  const dangerFeatures = [];
  const approachFeatures = [];
  const corridors = data.danger_corridors || [];
  const radarsWithCorridor = new Set(corridors.map((c) => c.radar_id));
  const colorByRadar = new Map();
  for (const r of data.radars || []) {
    colorByRadar.set(r.id, radarCategoryColor(r));
  }

  for (const c of corridors) {
    if (!c.coordinates || c.coordinates.length < 4) continue;
    const color = colorByRadar.get(c.radar_id) || "#c62828";
    dangerFeatures.push({
      type: "Feature",
      id: `dz:${c.radar_id}:${c.approach_id}`,
      geometry: { type: "Polygon", coordinates: [c.coordinates] },
      properties: {
        id: c.radar_id,
        approach_id: c.approach_id,
        kind: "corridor",
        half_width_m: c.half_width_m,
        category_color: color,
      },
    });
  }

  for (const r of data.radars || []) {
    const color = radarCategoryColor(r);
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
        category_color: color,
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
          category_color: color,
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
    const color = colorByRadar.get(radarId) || "#c62828";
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
          category_color: color,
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
    const place = humanAddress(r);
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
    const detailHref = radarDetailHref(r);
    const editHref = radarEditHref(r);
    const editLink = window.__gastonIsAdmin
      ? `<a class="row-edit" href="${escapeHtml(editHref)}" title="modifier">✎</a>`
      : "";
    li.innerHTML = `
      <span class="vma-badge" title="VMA" style="--cat-color:${escapeHtml(color)}">${escapeHtml(String(vma))}</span>
      <div class="row-main">
        <div class="row-title"><i class="cat-dot" style="background:${escapeHtml(color)}"></i>${escapeHtml(typeLabel)}${road ? ` · ${escapeHtml(String(road))}` : ""}</div>
        <div class="row-meta">${escapeHtml(String(place))}${place && dirLabel ? " · " : ""}${escapeHtml(String(dirLabel))}</div>
      </div>
      <a class="row-detail" href="${escapeHtml(detailHref)}" title="Détails">→</a>
      ${editLink}
      <span class="row-dist">${escapeHtml(distLabel)}</span>
    `;
    li.addEventListener("click", (ev) => {
      if (ev.target.closest("a.row-edit, a.row-detail")) return;
      if (SHEET && window.matchMedia("(max-width: 899px)").matches) {
        setSheetState("half");
      }
      focusRadar(r.id);
    });
    LIST.appendChild(li);
  }
}

function radarDetailHref(r) {
  return (
    `/radar.html?id=${encodeURIComponent(r.id)}` +
    `&lat=${encodeURIComponent(String(r.lat))}` +
    `&lon=${encodeURIComponent(String(r.lon))}`
  );
}

function radarEditHref(r) {
  return (
    `/radar-edit.html?id=${encodeURIComponent(r.id)}` +
    `&lat=${encodeURIComponent(String(r.lat))}` +
    `&lon=${encodeURIComponent(String(r.lon))}`
  );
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

function approachSummary(approaches) {
  const n = approaches.length;
  if (n === 0) return "Aucune approche";
  const lengths = approaches
    .map((a) => Number(a.distance_m))
    .filter((d) => Number.isFinite(d) && d > 0);
  const total = lengths.reduce((s, d) => s + d, 0);
  const max = lengths.length ? Math.max(...lengths) : 0;
  if (n === 1 && max > 0) return `1 approche · ${Math.round(max)} m`;
  if (total > 0) {
    return `${n} approche${n > 1 ? "s" : ""} · ${Math.round(total)} m`;
  }
  return `${n} approche${n > 1 ? "s" : ""}`;
}

function renderLegend(legend, radars) {
  if (!LEGEND_NODES.length) return;
  const present = new Set(
    (radars || []).map((r) => r.category?.id).filter(Boolean),
  );
  const items = (legend || []).filter((c) => present.has(c.id));
  const html =
    items.length === 0
      ? ""
      : items
          .map(
            (c) =>
              `<span><i style="background:${escapeHtml(c.color)}"></i>${escapeHtml(c.label)}</span>`,
          )
          .join("");
  for (const el of LEGEND_NODES) {
    el.hidden = items.length === 0;
    el.innerHTML = html;
  }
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
  const cat = r.category || {};
  const color = cat.color || "#c62828";
  const addr = humanAddress(r);
  const vma = r.vma ?? r.props?.vma;
  const detailHref = radarDetailHref(r);
  const pills = [
    `<span class="pop-pill" style="--pill-color:${escapeHtml(color)}">${escapeHtml(cat.label || r.type || "Radar")}</span>`,
  ];
  if (vma != null && vma !== "") {
    pills.push(
      `<span class="pop-pill pop-pill-tonal">${escapeHtml(String(vma))} km/h</span>`,
    );
  }
  popup
    .setLngLat([r.lon, r.lat])
    .setHTML(
      `<div class="pop pop-m3">` +
        `<div class="pop-pills">${pills.join("")}</div>` +
        (addr
          ? `<p class="pop-address">${escapeHtml(addr)}</p>`
          : `<p class="pop-address pop-address-muted">Adresse non renseignée</p>`) +
        `<p class="pop-approach">${escapeHtml(approachSummary(approaches))}</p>` +
        `<div class="pop-actions">` +
        `<a class="pop-cta" href="${escapeHtml(detailHref)}">Détails →</a>` +
        `<button type="button" class="pop-clear" id="popClear">Tout afficher</button>` +
        `</div>` +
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
/** Test/harness hook (?debug=1): stable radar ids currently in the upsert store. */
if (params.get("debug") === "1") {
  window.__gastonMap = map;
  window.__gastonRadarDebug = () => ({
    ids: [...viewportStore.radars.keys()],
    radars: [...viewportStore.radars.values()].map((r) => ({
      id: String(r.id),
      lat: r.lat,
      lon: r.lon,
    })),
    count: viewportStore.radars.size,
    generation: viewportStore.generation,
    provider: viewportStore.provider,
    selectedId,
    bounds: (() => {
      try {
        const b = map.getBounds();
        return {
          minLat: b.getSouth(),
          maxLat: b.getNorth(),
          minLon: b.getWest(),
          maxLon: b.getEast(),
        };
      } catch {
        return null;
      }
    })(),
  });
}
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
    const deepId = (params.get("id") || params.get("radar_id") || "").trim();
    if (deepId) {
      map.once("idle", () => {
        if (lastData?.radars?.some((r) => r.id === deepId)) {
          focusRadar(deepId, { fly: true });
        }
      });
    }
  });
}

/** One-shot GPS center on open — never fights a deep-link or a user pan. */
function maybeCenterOnGps() {
  if (hasDeepLink || hasRadarDeepLink || gpsCentered || userMovedMap) return;
  if (!navigator.geolocation) return;
  navigator.geolocation.getCurrentPosition(
    (pos) => {
      if (userMovedMap || gpsCentered || hasDeepLink) return;
      gpsCentered = true;
      suppressMoveFetch = true;
      map.flyTo({
        center: [pos.coords.longitude, pos.coords.latitude],
        zoom: 12.5,
        essential: true,
      });
      map.once("moveend", () => {
        suppressMoveFetch = false;
        scheduleViewportFetch();
      });
    },
    () => {
      /* Keep default center if denied / unavailable. */
    },
    { enableHighAccuracy: true, timeout: 10_000, maximumAge: 60_000 },
  );
}

map.once("load", () => {
  map.on("dragstart", () => {
    if (!suppressMoveFetch) userMovedMap = true;
  });
  map.on("zoomstart", (ev) => {
    if (!suppressMoveFetch && ev?.originalEvent) userMovedMap = true;
  });
  maybeCenterOnGps();
});
