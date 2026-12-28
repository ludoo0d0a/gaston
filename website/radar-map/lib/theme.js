/**
 * Theme preference: dark (default) | light | system.
 * Persisted in localStorage; applyTheme() sets data-theme on <html>.
 * Early boot: inline script in each HTML head (themeBoot.js snippet) must run first.
 */

export const THEME_STORAGE_KEY = "gaston-theme";
export const THEME_OPTIONS = ["dark", "light", "system"];

/** @returns {"dark"|"light"|"system"} */
export function getThemePreference() {
  try {
    const v = localStorage.getItem(THEME_STORAGE_KEY);
    if (v === "light" || v === "system" || v === "dark") return v;
  } catch {
    /* ignore */
  }
  return "dark";
}

/** @returns {"dark"|"light"} */
export function resolveTheme(pref = getThemePreference()) {
  if (pref === "light") return "light";
  if (pref === "system") {
    try {
      return window.matchMedia("(prefers-color-scheme: dark)").matches
        ? "dark"
        : "light";
    } catch {
      return "dark";
    }
  }
  return "dark";
}

/**
 * @param {"dark"|"light"|"system"} pref
 * @returns {"dark"|"light"} resolved
 */
export function setThemePreference(pref) {
  const next =
    pref === "light" || pref === "system" || pref === "dark" ? pref : "dark";
  try {
    localStorage.setItem(THEME_STORAGE_KEY, next);
  } catch {
    /* ignore */
  }
  return applyTheme(next);
}

/**
 * @param {"dark"|"light"|"system"} [pref]
 * @returns {"dark"|"light"}
 */
export function applyTheme(pref = getThemePreference()) {
  const resolved = resolveTheme(pref);
  document.documentElement.setAttribute("data-theme", resolved);
  document.documentElement.style.colorScheme = resolved;
  document.documentElement.dispatchEvent(
    new CustomEvent("gaston-theme", { detail: { preference: pref, resolved } }),
  );
  return resolved;
}

/** Wire system preference changes when preference === system. */
export function watchSystemTheme() {
  try {
    const mq = window.matchMedia("(prefers-color-scheme: dark)");
    const onChange = () => {
      if (getThemePreference() === "system") applyTheme("system");
    };
    if (mq.addEventListener) mq.addEventListener("change", onChange);
    else if (mq.addListener) mq.addListener(onChange);
  } catch {
    /* ignore */
  }
}

/** @param {"dark"|"light"|"system"} pref */
export function themePrefLabel(pref) {
  if (pref === "light") return "Clair";
  if (pref === "system") return "Système";
  return "Sombre";
}

/**
 * Compact cycle control (drawer / rail). Cycles dark → light → system → dark.
 * @returns {string} HTML
 */
export function themeToggleHtml(variant = "drawer") {
  const pref = getThemePreference();
  const label = themePrefLabel(pref);
  const title = "Thème (sombre / clair / système)";
  if (variant === "rail") {
    return `<button type="button" class="app-nav-item rail app-theme-toggle" data-theme-pref="${pref}" title="${title}" aria-label="${title}: ${label}">
      <span class="app-nav-icon" aria-hidden="true">${themeIconSvg()}</span>
      <span class="app-nav-label app-theme-toggle-label">${label}</span>
    </button>`;
  }
  return `<button type="button" class="app-nav-item drawer app-theme-toggle app-theme-toggle-row" data-theme-pref="${pref}" title="${title}" aria-label="${title}: ${label}">
    <span class="app-nav-icon" aria-hidden="true">${themeIconSvg()}</span>
    <span class="app-nav-label">Thème</span>
    <span class="app-theme-toggle-label">${label}</span>
  </button>`;
}

function themeIconSvg() {
  return `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 3a9 9 0 1 0 9 9c0-.46-.04-.92-.1-1.36a5.39 5.39 0 0 1-4.4 2.26 5.403 5.403 0 0 1-3.4-9.5c-.44-.06-.9-.1-1.36-.1z"/></svg>`;
}

/** Call after mountAppNav so the button(s) exist. */
export function bindThemeToggle(root = document) {
  applyTheme();
  watchSystemTheme();
  const buttons = root.querySelectorAll(".app-theme-toggle");
  if (!buttons.length) return;

  function syncButtons(pref) {
    const label = themePrefLabel(pref);
    for (const btn of buttons) {
      btn.dataset.themePref = pref;
      btn.setAttribute("aria-label", `Thème: ${label}`);
      const span = btn.querySelector(".app-theme-toggle-label");
      if (span) span.textContent = label;
    }
  }

  for (const btn of buttons) {
    btn.addEventListener("click", () => {
      const cur = getThemePreference();
      const order = ["dark", "light", "system"];
      const next = order[(order.indexOf(cur) + 1) % order.length];
      setThemePreference(next);
      syncButtons(next);
    });
  }
}

/** MapLibre raster style for the resolved theme. */
export function mapBasemapStyle(resolved = resolveTheme()) {
  if (resolved === "dark") {
    // Free vector dark style (no API key). CARTO dark rasters now watermark without a key.
    return "https://tiles.openfreemap.org/styles/dark";
  }
  return {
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
  };
}
