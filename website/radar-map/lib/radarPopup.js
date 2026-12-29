/**
 * Radar map popup markup + close/restore interaction helpers (display-only).
 */

import { formatSpeedKmH } from "./formatSpeed.js";

/**
 * Whether a map click should clear the current radar selection (and restore overlays).
 * Drag / zoom must not clear; a tap on a radar must not clear (caller switches selection).
 *
 * @param {{ radarHitCount: number, gestureWasPanOrZoom: boolean }} opts
 */
export function shouldClearSelectionOnMapClick({
  radarHitCount,
  gestureWasPanOrZoom,
}) {
  if (gestureWasPanOrZoom) return false;
  return !radarHitCount;
}

/** Popup "close" should restore overlays when a radar was selected. */
export function shouldRestoreOverlaysOnPopupClose(selectedId) {
  return selectedId != null && selectedId !== "";
}

/**
 * After an upsert/prune, clear selection (and popup) when the selected radar
 * is no longer in the visible snapshot — avoids orphan popups / dimmed overlays
 * with no close cross (GAS-23 + GAS-26).
 *
 * @param {string|null|undefined} selectedId
 * @param {Iterable<{ id?: string }>|null|undefined} radars
 */
export function shouldClearSelectionAfterUpsert(selectedId, radars) {
  if (selectedId == null || selectedId === "") return false;
  const id = String(selectedId);
  for (const r of radars || []) {
    if (r?.id != null && String(r.id) === id) return false;
  }
  return true;
}

/**
 * @param {{
 *   typeLabel: string,
 *   color: string,
 *   vma: unknown,
 *   address: string,
 *   approachText: string,
 *   detailHref: string,
 *   escapeHtml: (s: string) => string,
 * }} opts
 */
export function buildRadarPopupHtml({
  typeLabel,
  color,
  vma,
  address,
  approachText,
  detailHref,
  escapeHtml,
}) {
  const vmaLabel = formatSpeedKmH(vma);
  const pills =
    `<span class="pop-pill" style="--pill-color:${escapeHtml(color)}">${escapeHtml(typeLabel)}</span>` +
    `<span class="pop-pill pop-pill-tonal">${escapeHtml(vmaLabel)}</span>`;
  const addrHtml = address
    ? `<p class="pop-address">${escapeHtml(address)}</p>`
    : `<p class="pop-address pop-address-muted">Adresse non renseignée</p>`;
  return (
    `<div class="pop pop-m3">` +
    `<div class="pop-pills">${pills}</div>` +
    addrHtml +
    `<p class="pop-approach">${escapeHtml(approachText)}</p>` +
    `<div class="pop-actions">` +
    `<a class="pop-cta" href="${escapeHtml(detailHref)}">Détails →</a>` +
    `</div>` +
    `</div>`
  );
}
