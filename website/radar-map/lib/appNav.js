/**
 * Shared Material 3 app bar + modal drawer (mobile) / navigation rail (desktop).
 */
import { themeToggleHtml, bindThemeToggle } from "./theme.js";

/** @type {{ id: string, href: string, label: string, icon: string }[]} */
export const NAV_DESTINATIONS = [
  { id: "map", href: "/", label: "Carte", icon: "map" },
  { id: "stats", href: "/stats.html", label: "Stats", icon: "stats" },
  { id: "admin", href: "/admin.html", label: "Admin", icon: "admin" },
  { id: "about", href: "/about.html", label: "À propos", icon: "about" },
];

const ICONS = {
  map: `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M20.5 3l-.16.03L15 5.1 9 3 3.36 4.9c-.21.07-.36.25-.36.48V20.5c0 .28.22.5.5.5l.16-.03L9 18.9l6 2.1 5.64-1.9c.21-.07.36-.25.36-.48V3.5c0-.28-.22-.5-.5-.5zM15 19l-6-2.11V5l6 2.11V19z"/></svg>`,
  stats: `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M3 13h2v8H3v-8zm4-6h2v14H7V7zm4-4h2v18h-2V3zm4 8h2v10h-2V11zm4-4h2v14h-2V7z"/></svg>`,
  admin: `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M19.14 12.94c.04-.31.06-.63.06-.94s-.02-.63-.06-.94l2.03-1.58a.49.49 0 0 0 .12-.61l-1.92-3.32a.49.49 0 0 0-.59-.22l-2.39.96a7.2 7.2 0 0 0-1.62-.94l-.36-2.54A.48.48 0 0 0 14 2h-4a.48.48 0 0 0-.48.42l-.36 2.54c-.58.23-1.12.54-1.62.94l-2.39-.96a.49.49 0 0 0-.59.22L2.65 8.87a.49.49 0 0 0 .12.61l2.03 1.58c-.04.31-.06.63-.06.94s.02.63.06.94L2.77 14.5a.49.49 0 0 0-.12.61l1.92 3.32c.12.22.37.3.59.22l2.39-.96c.5.4 1.04.71 1.62.94l.36 2.54c.05.24.24.42.48.42h4c.24 0 .44-.18.48-.42l.36-2.54c.58-.23 1.12-.54 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32a.49.49 0 0 0-.12-.61l-2.01-1.58zM12 15.6A3.6 3.6 0 1 1 12 8.4a3.6 3.6 0 0 1 0 7.2z"/></svg>`,
  about: `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z"/></svg>`,
  menu: `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M3 6h18v2H3V6zm0 5h18v2H3v-2zm0 5h18v2H3v-2z"/></svg>`,
  close: `<svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12 19 6.41z"/></svg>`,
};

/** @type {((open: boolean) => void) | null} */
let setDrawerOpen = null;
/** @type {HTMLElement | null} */
let lastFocusBeforeOpen = null;

/** Close the mobile nav drawer (no-op on desktop / before mount). */
export function closeAppNav() {
  setDrawerOpen?.(false);
}

/**
 * @param {{
 *   active: string,
 *   title: string,
 *   trailingHtml?: string,
 *   drawerTopHtml?: string,
 * }} opts
 */
export function mountAppNav(opts) {
  const {
    active,
    title,
    trailingHtml = "",
    drawerTopHtml = "",
  } = opts;
  document.body.classList.add("has-app-nav");

  let root = document.getElementById("app-nav-root");
  if (!root) {
    root = document.createElement("div");
    root.id = "app-nav-root";
    document.body.prepend(root);
  }

  const links = (variant) =>
    NAV_DESTINATIONS.map((d) => {
      const isActive = d.id === active;
      return `<a class="app-nav-item ${variant}${isActive ? " is-active" : ""}" href="${d.href}" ${isActive ? 'aria-current="page"' : ""}>
        <span class="app-nav-icon">${ICONS[d.icon] || ""}</span>
        <span class="app-nav-label">${d.label}</span>
      </a>`;
    }).join("");

  root.innerHTML = `
    <header class="app-top-bar" role="banner">
      <button type="button" class="app-icon-btn app-nav-open" aria-label="Ouvrir le menu" aria-controls="app-nav-drawer" aria-expanded="false">
        ${ICONS.menu}
      </button>
      <div class="app-top-titles">
        <a class="app-brand" href="/">Gaston</a>
        <h1 class="app-page-title">${escapeHtml(title)}</h1>
      </div>
      <div class="app-top-trailing">${trailingHtml}</div>
    </header>
    <nav class="app-nav-rail" aria-label="Navigation principale">
      ${links("rail")}
      <div class="app-nav-rail-spacer"></div>
      ${themeToggleHtml("rail")}
    </nav>
    <div class="app-nav-scrim" hidden></div>
    <aside class="app-nav-drawer" id="app-nav-drawer" hidden aria-label="Menu">
      <div class="app-nav-drawer-head">
        <strong>Gaston</strong>
        <button type="button" class="app-icon-btn app-nav-close" aria-label="Fermer le menu">${ICONS.close}</button>
      </div>
      ${drawerTopHtml ? `<div class="app-nav-drawer-top">${drawerTopHtml}</div>` : ""}
      <nav class="app-nav-drawer-list">${links("drawer")}</nav>
      <div class="app-nav-drawer-footer">
        ${themeToggleHtml("drawer")}
      </div>
    </aside>
  `;

  const openBtn = root.querySelector(".app-nav-open");
  const closeBtn = root.querySelector(".app-nav-close");
  const drawer = root.querySelector(".app-nav-drawer");
  const scrim = root.querySelector(".app-nav-scrim");

  function setOpen(open) {
    const wasOpen = document.body.classList.contains("app-nav-open");
    drawer.hidden = !open;
    scrim.hidden = !open;
    openBtn.setAttribute("aria-expanded", open ? "true" : "false");
    document.body.classList.toggle("app-nav-open", open);
    if (open && !wasOpen) {
      lastFocusBeforeOpen =
        document.activeElement instanceof HTMLElement
          ? document.activeElement
          : openBtn;
      queueMicrotask(() => closeBtn?.focus());
    } else if (!open && wasOpen) {
      const restore =
        lastFocusBeforeOpen && document.contains(lastFocusBeforeOpen)
          ? lastFocusBeforeOpen
          : openBtn;
      queueMicrotask(() => restore?.focus());
      lastFocusBeforeOpen = null;
    }
  }

  setDrawerOpen = setOpen;

  openBtn?.addEventListener("click", () => setOpen(true));
  closeBtn?.addEventListener("click", () => setOpen(false));
  scrim?.addEventListener("click", () => setOpen(false));
  document.addEventListener("keydown", (ev) => {
    if (ev.key === "Escape" && document.body.classList.contains("app-nav-open")) {
      setOpen(false);
    }
  });

  bindThemeToggle(root);
}

function escapeHtml(s) {
  return String(s)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}
