/**
 * Compact M3 empty / error / loading panels for async cards.
 */

/**
 * @param {HTMLElement|null} el
 * @param {{ title: string, message?: string, retryId?: string, kind?: string }} opts
 */
export function renderPanelMessage(el, opts) {
  if (!el) return;
  const kind = opts.kind || "empty";
  const retry = opts.retryId
    ? `<button type="button" class="m3-btn m3-btn-tonal m3-btn-sm" data-panel-retry="${opts.retryId}">Réessayer</button>`
    : "";
  el.innerHTML = `<div class="m3-panel-state is-${kind}" role="status">
    <p class="m3-panel-title">${escapeHtml(opts.title)}</p>
    ${opts.message ? `<p class="m3-panel-msg">${escapeHtml(opts.message)}</p>` : ""}
    ${retry}
  </div>`;
}

/**
 * @param {HTMLElement|null} el
 * @param {string} [label]
 */
export function renderPanelLoading(el, label = "Chargement…") {
  if (!el) return;
  el.innerHTML = `<div class="m3-panel-state is-loading" role="status" aria-live="polite">
    <p class="m3-panel-title">${escapeHtml(label)}</p>
  </div>`;
}

export function clearPanel(el) {
  if (el) el.innerHTML = "";
}

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}
