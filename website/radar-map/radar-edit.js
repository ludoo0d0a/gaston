/**
 * Dedicated single-radar override editor + optional OSM recompute dispatch.
 */
import { readResponseJson, responseErrorMessage } from "./lib/httpJson.js";

const params = new URLSearchParams(location.search);
const radarId = (params.get("id") || params.get("radar_id") || "").trim();
const latParam = params.get("lat");
const lonParam = params.get("lon");

const radarMeta = document.getElementById("radarMeta");
const ovRadarId = document.getElementById("ovRadarId");
const ovBidir = document.getElementById("ovBidir");
const ovDirection = document.getElementById("ovDirection");
const ovDisabled = document.getElementById("ovDisabled");
const ovNote = document.getElementById("ovNote");
const ovRegion = document.getElementById("ovRegion");
const resultCard = document.getElementById("resultCard");
const resultState = document.getElementById("resultState");
const resultJobs = document.getElementById("resultJobs");
const resultRaw = document.getElementById("resultRaw");
const backMap = document.getElementById("backMap");

ovRadarId.value = radarId;

if (latParam && lonParam) {
  const lat = Number(latParam);
  const lon = Number(lonParam);
  if (Number.isFinite(lat) && Number.isFinite(lon)) {
    backMap.href = `/?lat=${encodeURIComponent(lat)}&lon=${encodeURIComponent(lon)}&radius=8`;
  }
}

function showResult(data) {
  resultCard.hidden = false;
  resultState.textContent = data.ok
    ? data.message || "OK"
    : responseErrorMessage(data, data.message || "Échec");
  resultJobs.innerHTML = "";
  for (const job of data.jobs || []) {
    const li = document.createElement("li");
    li.textContent = job.name
      ? `${job.ok ? "✓" : "✗"} ${job.name}${job.hint ? ` — ${job.hint}` : ""}`
      : JSON.stringify(job);
    resultJobs.appendChild(li);
  }
  if (data.override) {
    resultRaw.hidden = false;
    resultRaw.textContent = JSON.stringify(data.override, null, 2);
  } else if (data.raw || data.error) {
    resultRaw.hidden = false;
    resultRaw.textContent = JSON.stringify(data, null, 2);
  } else {
    resultRaw.hidden = true;
  }
}

async function postAction(payload) {
  const res = await fetch("/api/admin", {
    method: "POST",
    credentials: "same-origin",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  });
  const data = await readResponseJson(res);
  if (!res.ok && data.ok !== false) data.ok = false;
  showResult(data);
  return data;
}

function fillOverride(o) {
  if (!o) {
    ovBidir.value = "unset";
    ovDirection.value = "";
    ovDisabled.checked = false;
    ovNote.value = "";
    return;
  }
  ovBidir.value =
    o.bidirectional === true ? "true" : o.bidirectional === false ? "false" : "unset";
  ovDirection.value = o.direction || "";
  ovDisabled.checked = Boolean(o.disabled);
  ovNote.value = o.note || "";
}

async function load() {
  if (!radarId) {
    radarMeta.textContent = "Paramètre id manquant (?id=fr_radar_…)";
    document.getElementById("editCard").hidden = true;
    document.getElementById("btnRecompute").disabled = true;
    return;
  }
  const bits = [radarId];
  if (latParam && lonParam) bits.push(`${latParam}, ${lonParam}`);
  radarMeta.textContent = bits.join(" · ");

  try {
    const data = await postAction({
      action: "get-radar-override",
      radar_id: radarId,
    });
    if (data.ok && data.override) {
      fillOverride(data.override);
      resultState.textContent = `Override chargé · ${data.override.updated_at || ""}`;
    } else if (data.ok) {
      fillOverride(null);
      resultState.textContent = "Aucun override — valeurs source";
    }
  } catch (err) {
    showResult({ ok: false, message: String(err?.message || err), jobs: [] });
  }
}

document.getElementById("btnSave").addEventListener("click", async () => {
  const bidir = ovBidir.value;
  const directionRaw = ovDirection.value.trim();
  const payload = {
    action: "set-radar-override",
    radar_id: radarId,
    disabled: ovDisabled.checked,
    note: ovNote.value.trim() || null,
  };
  if (bidir === "true") payload.bidirectional = true;
  else if (bidir === "false") payload.bidirectional = false;
  else payload.bidirectional = null;
  payload.direction = directionRaw === "" ? null : directionRaw;
  const data = await postAction(payload);
  if (data.ok && data.override) {
    fillOverride(data.override);
    resultState.textContent = `Override ${data.override.radar_id} enregistré`;
  }
});

document.getElementById("btnDelete").addEventListener("click", async () => {
  if (!confirm(`Supprimer l’override de ${radarId} ?`)) return;
  const data = await postAction({
    action: "delete-radar-override",
    radar_id: radarId,
  });
  if (data.ok) {
    fillOverride(null);
    resultState.textContent = "Override supprimé";
  }
});

document.getElementById("btnRecompute").addEventListener("click", async () => {
  const payload = {
    action: "recompute-radar-approaches",
    radar_id: radarId,
    lat: latParam == null ? undefined : Number(latParam),
    lon: lonParam == null ? undefined : Number(lonParam),
    region: ovRegion.value.trim() || undefined,
    target: "remote",
  };
  await postAction(payload);
});

void load();
