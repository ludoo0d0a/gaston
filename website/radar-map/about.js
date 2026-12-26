import { mountAppNav } from "./lib/appNav.js";
import { registerAppServiceWorker } from "./lib/registerSw.js";

registerAppServiceWorker();
mountAppNav({ active: "about", title: "À propos" });

const metaSha = document.getElementById("metaSha");
const metaDeploy = document.getElementById("metaDeploy");
const metaDataset = document.getElementById("metaDataset");
const workflowList = document.getElementById("workflowList");

async function loadBuildInfo() {
  try {
    const res = await fetch(`/data/build-info.json?v=${Date.now()}`, {
      cache: "no-store",
    });
    if (!res.ok) throw new Error(String(res.status));
    const info = await res.json();
    metaSha.textContent = info.gitSha || "—";
    metaDeploy.textContent = info.deployedAt || "—";
  } catch {
    metaSha.textContent = "—";
    metaDeploy.textContent = document.lastModified || "—";
  }
  const fromSession = sessionStorage.getItem("gastonDatasetVersion");
  if (fromSession) {
    metaDataset.textContent = fromSession;
  } else {
    metaDataset.textContent = "(ouvrir la carte pour hydrater le manifeste)";
  }
}

async function loadWorkflows() {
  try {
    const res = await fetch("/data/workflows.json", { cache: "no-store" });
    if (!res.ok) throw new Error(String(res.status));
    const cfg = await res.json();
    const base = cfg.actionsBase || "https://github.com/ludoo0d0a/gaston/actions/workflows";
    workflowList.innerHTML = "";
    for (const w of cfg.workflows || []) {
      const card = document.createElement("article");
      card.className = "workflow-card";
      const inputs = (w.inputs || [])
        .map((i) => `<li>${escapeHtml(i)}</li>`)
        .join("");
      card.innerHTML = `
        <h3>${escapeHtml(w.name)}</h3>
        <p>${escapeHtml(w.summary || "")}</p>
        <p><strong>Quand :</strong> ${escapeHtml(w.when || "")}</p>
        ${inputs ? `<p><strong>Inputs</strong></p><ul>${inputs}</ul>` : ""}
        <p><strong>Durée estimée :</strong> ${escapeHtml(w.duration || "")}</p>
        <p class="wf-cost"><strong>Coût D1/R2 :</strong> ${escapeHtml(w.cost || "")}</p>
        ${w.d1Heavy ? `<p class="wf-heavy">⚠ D1-heavy — ne pas lancer sous quota Free saturé</p>` : ""}
        <p><a href="${base}/${encodeURIComponent(w.file)}" target="_blank" rel="noopener">Ouvrir dans GitHub Actions →</a></p>
      `;
      workflowList.appendChild(card);
    }
  } catch (e) {
    workflowList.innerHTML = `<p class="error">Impossible de charger workflows.json (${escapeHtml(e.message || e)})</p>`;
  }
}

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

void loadBuildInfo();
void loadWorkflows();
