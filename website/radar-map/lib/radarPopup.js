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
