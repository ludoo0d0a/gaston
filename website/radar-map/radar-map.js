/**
 * Gaston radar map — calls Worker GET /v1/public/radar-map (never APP_API_KEY).
 */
const STATUS = document.getElementById("status");
const LIST = document.getElementById("radarList");
const ATTR = document.getElementById("attribution");
const FORM = document.getElementById("controls");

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

let popup = new maplibregl.Popup({ closeButton: true, maxWidth: "280px" });
let lastData = null;

map.on("load", () => {
  map.addSource("danger-zones", {
    type: "geojson",
    data: emptyFc(),
  });
  map.addSource("approaches", {
    type: "geojson",
    data: emptyFc(),
  });
  map.addSource("radars", {
    type: "geojson",
    data: emptyFc(),
  });

  map.addLayer({
    id: "danger-fill",
    type: "fill",
    source: "danger-zones",
    paint: {
      "fill-color": "#e53935",
      "fill-opacity": 0.18,
    },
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
    layout: {
      "line-cap": "round",
      "line-join": "round",
    },
  });
  map.addLayer({
    id: "radar-circle",
    type: "circle",
    source: "radars",
    paint: {
      "circle-radius": 7,
      "circle-color": "#7c4dff",
      "circle-stroke-width": 2,
      "circle-stroke-color": "#fff",
    },
  });

  map.on("click", "radar-circle", (e) => {
    const f = e.features?.[0];
    if (!f) return;
    focusRadar(f.properties.id);
  });
  map.on("mouseenter", "radar-circle", () => {
    map.getCanvas().style.cursor = "pointer";
  });
  map.on("mouseleave", "radar-circle", () => {
    map.getCanvas().style.cursor = "";
  });
});

function emptyFc() {
  return { type: "FeatureCollection", features: [] };
}

/** Approximate circle as polygon (lon/lat). */
function circlePolygon(lon, lat, radiusM, steps = 64) {
  const coords = [];
  const latRad = (lat * Math.PI) / 180;
  const mPerDegLat = 111320;
  const mPerDegLon = 111320 * Math.cos(latRad);
  for (let i = 0; i <= steps; i++) {
    const a = (i / steps) * Math.PI * 2;
    const dLat = (Math.sin(a) * radiusM) / mPerDegLat;
    const dLon = (Math.cos(a) * radiusM) / mPerDegLon;
    coords.push([lon + dLon, lat + dLat]);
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

/** Build radar-map request URL (same-origin proxy or Worker base). */
function radarMapUrl(apiBase, { lat, lon, radius, provider }) {
  const empty = !apiBase || apiBase === "/api";
  const url = empty
    ? new URL("/api/radar-map", window.location.origin)
    : new URL(`${apiBase.replace(/\/$/, "")}/v1/public/radar-map`);
  url.searchParams.set("lat", String(lat));
  url.searchParams.set("lon", String(lon));
  url.searchParams.set("radius_km", String(radius));
  url.searchParams.set("limit", "200");
  if (provider) url.searchParams.set("provider", provider);
  return url;
}

async function loadMap(ev) {
  ev?.preventDefault();
  const { apiBase, webKey, lat, lon, radius, provider } = formValues();
  if (!Number.isFinite(lat) || !Number.isFinite(lon)) {
    setStatus("Lat/lon invalides", true);
    return;
  }
  setStatus("Chargement…");
  const url = radarMapUrl(apiBase, { lat, lon, radius, provider });

  const headers = {};
  if (webKey) headers.Authorization = `Bearer ${webKey}`;

  let data;
  try {
    const res = await fetch(url, { headers, credentials: "same-origin" });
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
    setStatus(`Réseau: ${e.message}`, true);
    return;
  }

  lastData = data;
  renderData(data);
  map.flyTo({ center: [lon, lat], zoom: radius <= 5 ? 13.5 : 12 });
  const nR = data.meta?.count_radars ?? 0;
  const nA = data.meta?.count_approaches ?? 0;
  let msg = `${nR} radar(s), ${nA} approche(s) — auth=${data.meta?.auth ?? "?"}`;
  if (nR === 0) {
    msg +=
      " — base vide (Radars seed France / Luxembourg + radar-approaches-*, fixture=false)";
  }
  setStatus(msg);
  ATTR.textContent = (data.meta?.attribution || []).join(" · ");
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
        bidirectional: r.bidirectional,
        danger_radius_m: r.danger_radius_m,
      },
    });
    // Fallback disc only when no approach corridor exists for this radar.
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
    const country =
      r.country ||
      (String(r.id).startsWith("lu_")
        ? "LU"
        : String(r.id).startsWith("fr_")
          ? "FR"
          : "");
    li.innerHTML = `
      <div class="id">${escapeHtml(r.id)}${country ? ` · ${country}` : ""}</div>
      <div class="title">VMA ${r.vma ?? "?"} · ${escapeHtml(r.type || r.kind || "radar")}</div>
      <div class="meta">${r.lat.toFixed(5)}, ${r.lon.toFixed(5)} · corridor ${r.danger_radius_m} m · ${dirLabel}</div>
      <div class="approaches">${approaches
        .map(
          (a, i) =>
            `Approche ${i + 1}: ${Math.round(a.distance_m || 0)} m` +
            (a.approach_bearing_deg != null
              ? ` · ${Math.round(a.approach_bearing_deg)}°`
              : "") +
            (a.ref || a.name ? ` · ${a.ref || a.name}` : ""),
        )
        .join("<br>") || "Pas d’approche en base"}</div>
    `;
    li.addEventListener("click", () => focusRadar(r.id));
    LIST.appendChild(li);
  }
}

function focusRadar(id) {
  if (!lastData) return;
  const r = (lastData.radars || []).find((x) => x.id === id);
  if (!r) return;
  [...LIST.children].forEach((li) => {
    li.classList.toggle("active", li.dataset.id === id);
  });
  map.flyTo({ center: [r.lon, r.lat], zoom: 14.2 });
  const approaches = (lastData.approaches || []).filter((a) => a.radar_id === id);
  const lines = approaches
    .map(
      (a, i) =>
        `<div>Approche ${i + 1}: <strong>${Math.round(a.distance_m || 0)} m</strong>` +
        (a.approach_bearing_deg != null
          ? ` · cap ${Math.round(a.approach_bearing_deg)}°`
          : "") +
        `</div>`,
    )
    .join("");
  popup
    .setLngLat([r.lon, r.lat])
    .setHTML(
      `<strong>${escapeHtml(r.id)}</strong>` +
        `<div>VMA ${r.vma ?? "?"} · type ${escapeHtml(r.type || "?")}</div>` +
        `<div>Corridor amont ${r.danger_radius_m} m` +
        (r.bidirectional ? " · double sens" : "") +
        `</div>${lines}`,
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

// Deep-link helpers: ?lat=&lon=&radius_km=
const params = new URLSearchParams(location.search);
if (params.has("lat")) FORM.lat.value = params.get("lat");
if (params.has("lon")) FORM.lon.value = params.get("lon");
if (params.has("radius_km")) FORM.radius.value = params.get("radius_km");
if (params.has("api")) FORM.apiBase.value = params.get("api");

// Local file / http.server → Worker on :8787. Production Pages → same-origin /api proxy.
const isLocalHost =
  location.hostname === "localhost" ||
  location.hostname === "127.0.0.1" ||
  location.protocol === "file:";
if (!params.has("api") && isLocalHost) {
  FORM.apiBase.value = "http://127.0.0.1:8787";
}

// Dev controls (API URL, clé web, Charger) : localhost ou ?dev=1.
const devOn = params.get("dev") === "1" || isLocalHost;
const devBox = document.getElementById("devSettings");
if (devBox && !devOn) devBox.hidden = true;

// Auto-load when opened with coords (or always on hosted site).
if (params.has("lat") || !isLocalHost) {
  void loadMap();
}
