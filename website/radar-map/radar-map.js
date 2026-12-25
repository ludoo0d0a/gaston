/**
 * Gaston radar map — calls Worker GET /v1/public/radar-map (never APP_API_KEY).
 * Normal use: pan/zoom refreshes the viewport (debounced, cancellable).
 * Dev controls (API / clé / Charger) only on localhost or ?dev=1.
 */
const STATUS = document.getElementById("status");
const LIST = document.getElementById("radarList");
const ATTR = document.getElementById("attribution");
const FORM = document.getElementById("controls");
const LIMITED = document.getElementById("limitedNotice");

const map = new maplibregl.Map({
  container: "map",
  style: {
    version: 8,
    sources: {
      osm: {
        type: "raster",
        tiles: ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
        tileSize: 256,
        attribution: "© OpenStreetMap contributors",
      },
    },
    layers: [{ id: "osm", type: "raster", source: "osm" }],
  },
  center: [5.955, 49.45],
  zoom: 12.5,
});

map.addControl(new maplibregl.NavigationControl(), "top-left");

let popup = new maplibregl.Popup({ closeButton: true, maxWidth: "360px" });
let lastData = null;
let abortCtrl = null;
let debounceTimer = null;
let suppressMoveFetch = false;

map.on("load", () => {
  map.addSource("danger-zones", { type: "geojson", data: emptyFc() });
  map.addSource("approaches", { type: "geojson", data: emptyFc() });
  map.addSource("radars", { type: "geojson", data: emptyFc() });

  map.addLayer({
    id: "danger-fill",
    type: "fill",
    source: "danger-zones",
    paint: { "fill-color": "#e53935", "fill-opacity": 0.18 },
  });
  map.addLayer({
    id: "danger-outline",
    type: "line",
    source: "danger-zones",
    paint: {
      "line-color": "#c62828",
      "line-width": 1.5,
      "line-opacity": 0.7,
    },
  });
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
  map.addLayer({
    id: "radar-circle",
    type: "circle",
    source: "radars",
    paint: {
      "circle-radius": 7,
      "circle-color": "#c62828",
      "circle-stroke-width": 2,
      "circle-stroke-color": "#fff",
    },
  });

  map.on("click", "radar-circle", (e) => {
    const f = e.features?.[0];
    if (!f) return;
    focusRadar(f.properties.id, { fly: false });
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
  // Approximate radius covering the half-diagonal of the viewport.
  const ne = b.getNorthEast();
  const sw = b.getSouthWest();
  const dLat = (ne.lat - sw.lat) / 2;
  const dLon = (ne.lng - sw.lng) / 2;
  const radius = Math.min(
    100,
    Math.max(2, Math.sqrt(dLat * dLat + dLon * dLon) * 111.32 * 1.15),
  );
  return {
    apiBase,
    webKey,
    lat: c.lat,
    lon: c.lng,
    radius,
    provider,
    minLat: sw.lat,
    maxLat: ne.lat,
    minLon: sw.lng,
    maxLon: ne.lng,
  };
}

function scheduleViewportFetch() {
  clearTimeout(debounceTimer);
  debounceTimer = setTimeout(() => {
    void fetchRadars(viewportQuery(), { fly: false });
  }, 350);
}

async function fetchRadars(query, { fly = false } = {}) {
  if (abortCtrl) abortCtrl.abort();
  abortCtrl = new AbortController();
  setStatus("Chargement…");
  const url = radarMapUrl(query.apiBase, query);
  const headers = {};
  if (query.webKey) headers.Authorization = `Bearer ${query.webKey}`;

  let data;
  try {
    const res = await fetch(url, {
      headers,
      credentials: "same-origin",
      signal: abortCtrl.signal,
    });
    const text = await res.text();
    data = JSON.parse(text);
    if (!res.ok) {
      setStatus(
        `Erreur ${res.status}: ${data?.error?.message || text.slice(0, 200)}`,
        true,
      );
      return;
    }
  } catch (e) {
    if (e?.name === "AbortError") return;
    setStatus(`Réseau: ${e.message}`, true);
    return;
  }

  lastData = data;
  renderData(data);
  if (fly) {
    suppressMoveFetch = true;
    map.flyTo({
      center: [query.lon, query.lat],
      zoom: query.radius <= 5 ? 13.5 : 12,
    });
    map.once("moveend", () => {
      suppressMoveFetch = false;
    });
  }
  const nR = data.meta?.count_radars ?? 0;
  const nA = data.meta?.count_approaches ?? 0;
  let msg = `${nR} radar(s), ${nA} approche(s)`;
  if (data.meta?.limited) {
    msg += ` — limités à ${data.meta.limit} / ${data.meta.total_candidates}`;
  }
  if (nR === 0) {
    msg +=
      " — base vide (Radars seed France / Luxembourg + radar-approaches-*)";
  }
  setStatus(msg);
  if (LIMITED) {
    LIMITED.hidden = !data.meta?.limited;
    LIMITED.textContent = data.meta?.limited
      ? data.meta.note ||
        "Résultats limités — zoomez pour voir tous les radars de la zone."
      : "";
  }
  ATTR.textContent = (data.meta?.attribution || []).join(" · ");
}

/** Dev « Charger » : centre sur lat/lon du formulaire puis recharge ce rayon. */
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
      geometry: { type: "Point", coordinates: [r.lon, r.lat] },
      properties: {
        id: r.id,
        vma: r.vma,
        type: r.type,
        country: r.country,
        bidirectional: r.bidirectional,
        danger_radius_m: r.danger_radius_m,
      },
    });
    if (!radarsWithCorridor.has(r.id)) {
      dangerFeatures.push({
        type: "Feature",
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

  LIST.innerHTML = "";
  for (const r of data.radars || []) {
    const approaches = byRadar.get(r.id) || [];
    const li = document.createElement("li");
    li.dataset.id = r.id;
    const dirLabel = r.bidirectional
      ? "double sens"
      : approaches[0]?.approach_bearing_deg != null
        ? `cap ${Math.round(approaches[0].approach_bearing_deg)}°`
        : "sens n/d";
    const country = r.country || "";
    li.innerHTML = `
      <div class="id">${escapeHtml(r.id)}${country ? ` · ${escapeHtml(country)}` : ""}</div>
      <div class="title">VMA ${r.vma ?? "?"} · ${escapeHtml(r.type || r.kind || "radar")}</div>
      <div class="meta">${r.lat.toFixed(5)}, ${r.lon.toFixed(5)} · corridor ${r.danger_radius_m} m · ${dirLabel}</div>
      <div class="approaches">${
        approaches
          .map(
            (a, i) =>
              `Approche ${i + 1}: ${Math.round(a.distance_m || 0)} m` +
              (a.approach_bearing_deg != null
                ? ` · ${Math.round(a.approach_bearing_deg)}°`
                : "") +
              (a.ref || a.name ? ` · ${a.ref || a.name}` : ""),
          )
          .join("<br>") || "Pas d’approche en base"
      }</div>
    `;
    li.addEventListener("click", () => focusRadar(r.id));
    LIST.appendChild(li);
  }
}

function row(label, value) {
  if (value == null || value === "") return "";
  return `<div class="pop-row"><span>${escapeHtml(label)}</span> ${escapeHtml(String(value))}</div>`;
}

function focusRadar(id, { fly = true } = {}) {
  if (!lastData) return;
  const r = (lastData.radars || []).find((x) => x.id === id);
  if (!r) return;
  [...LIST.children].forEach((li) => {
    li.classList.toggle("active", li.dataset.id === id);
  });
  if (fly) {
    suppressMoveFetch = true;
    map.flyTo({ center: [r.lon, r.lat], zoom: 14.2 });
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
    .map(
      (p) =>
        `<div class="pop-row">${escapeHtml(p.provider || "?")} · ${escapeHtml(p.external_id || "")}` +
        (p.imported_at ? ` · ${escapeHtml(p.imported_at)}` : "") +
        `</div>`,
    )
    .join("");

  popup
    .setLngLat([r.lon, r.lat])
    .setHTML(
      `<div class="pop">` +
        `<strong>${escapeHtml(r.id)}</strong>` +
        row("pays", r.country) +
        row("source", r.source) +
        row("VMA", r.vma) +
        row("type", r.type || r.kind) +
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
        (approachHtml || "<div>Pas d’approche en base</div>") +
        `</div>`,
    )
    .addTo(map);
}

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

FORM.addEventListener("submit", loadMap);

const params = new URLSearchParams(location.search);
if (params.has("lat")) FORM.lat.value = params.get("lat");
if (params.has("lon")) FORM.lon.value = params.get("lon");
if (params.has("radius") || params.has("radius_km")) {
  FORM.radius.value = params.get("radius") || params.get("radius_km");
}
if (params.has("api")) FORM.apiBase.value = params.get("api");

const isLocalHost =
  location.hostname === "localhost" ||
  location.hostname === "127.0.0.1" ||
  location.protocol === "file:";
if (!params.has("api") && isLocalHost) {
  FORM.apiBase.value = "http://127.0.0.1:8787";
}

const devOn = params.get("dev") === "1" || isLocalHost;
const devBox = document.getElementById("devSettings");
if (devBox && !devOn) devBox.hidden = true;

if (params.has("lat")) {
  void loadMap();
} else if (!isLocalHost) {
  map.once("load", () => scheduleViewportFetch());
}
