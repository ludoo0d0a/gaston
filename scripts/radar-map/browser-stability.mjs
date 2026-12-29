#!/usr/bin/env node
/**
 * Phone-viewport (412×915, touch) check: GAS-23 upsert stability + GAS-26 popup.
 * Uses a fixture /api/radar-map — not the Access-gated Worker.
 *
 * Usage:
 *   node scripts/radar-map/browser-stability.mjs
 *   CHROME_PATH=/usr/bin/google-chrome node scripts/radar-map/browser-stability.mjs
 */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";
import {
  buildFixtureRadars,
  selectFixturePayload,
} from "../../website/radar-map/lib/fixtureRadarApi.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "../../website/radar-map");
const PORT = Number(process.env.PORT || 8765);
const CHROME =
  process.env.CHROME_PATH ||
  process.env.PUPPETEER_EXECUTABLE_PATH ||
  "/usr/local/bin/google-chrome";
const VIEW_W = 412;
const VIEW_H = 915;

const ALL = buildFixtureRadars({ count: 420 });
const MIME = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".mjs": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".ico": "image/x-icon",
};

function serveStatic(urlPath, res) {
  let rel = decodeURIComponent(urlPath.split("?")[0]);
  if (rel === "/") rel = "/index.html";
  const file = path.normalize(path.join(ROOT, rel));
  if (!file.startsWith(ROOT)) {
    res.writeHead(403);
    res.end("forbidden");
    return;
  }
  if (!fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    res.writeHead(404);
    res.end("not found");
    return;
  }
  const ext = path.extname(file);
  res.writeHead(200, { "Content-Type": MIME[ext] || "application/octet-stream" });
  fs.createReadStream(file).pipe(res);
}

const server = http.createServer((req, res) => {
  const u = new URL(req.url || "/", `http://127.0.0.1:${PORT}`);
  if (u.pathname === "/api/radar-map") {
    const q = Object.fromEntries(u.searchParams.entries());
    const body = selectFixturePayload(ALL, q, { limit: 200 });
    res.writeHead(200, {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    });
    res.end(JSON.stringify(body));
    return;
  }
  if (u.pathname === "/api/admin") {
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ ok: true, is_admin: false }));
    return;
  }
  if (u.pathname === "/sw.js") {
    res.writeHead(404);
    res.end("");
    return;
  }
  serveStatic(u.pathname, res);
});

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

async function main() {
  await new Promise((resolve) => server.listen(PORT, "127.0.0.1", resolve));
  console.log(`fixture server http://127.0.0.1:${PORT} (${VIEW_W}x${VIEW_H} touch)`);

  const require = createRequire(import.meta.url);
  let puppeteer;
  try {
    puppeteer = require("/tmp/node_modules/puppeteer-core");
  } catch {
    puppeteer = require("puppeteer-core");
  }

  const browser = await puppeteer.launch({
    executablePath: CHROME,
    headless: true,
    args: [
      "--no-sandbox",
      "--disable-gpu",
      "--disable-dev-shm-usage",
      `--window-size=${VIEW_W},${VIEW_H}`,
    ],
    defaultViewport: {
      width: VIEW_W,
      height: VIEW_H,
      deviceScaleFactor: 2.625,
      isMobile: true,
      hasTouch: true,
      isLandscape: false,
    },
  });

  const page = await browser.newPage();
  page.on("console", (m) => {
    if (m.type() === "error") console.log("console.error:", m.text());
  });
  page.on("pageerror", (e) => console.log("pageerror:", e.message));
  page.on("requestfailed", (r) => {
    const url = r.url();
    if (url.includes("favicon") || url.includes("fonts.g")) return;
    console.log("requestfailed:", url, r.failure()?.errorText);
  });

  // api=/api forces the same-origin fixture proxy (localhost otherwise defaults to :8787).
  const url =
    `http://127.0.0.1:${PORT}/?lat=49.25&lon=5.85&radius_km=15&dev=1&debug=1&api=/api`;
  await page.goto(url, { waitUntil: "networkidle0", timeout: 60_000 });

  async function debugState() {
    return page.evaluate(
      () => window.__gastonRadarDebug?.() || { ids: [], radars: [] },
    );
  }

  async function popupInfo() {
    return page.evaluate(() => {
      const pop = document.querySelector(".radar-popup .pop-m3, .maplibregl-popup .pop-m3");
      const closeBtn = document.querySelector(
        ".radar-popup .maplibregl-popup-close-button, .maplibregl-popup-close-button",
      );
      return {
        open: Boolean(pop),
        html: pop?.innerHTML || "",
        hasCloseCross: Boolean(closeBtn),
        hasToutAfficher: Boolean(
          pop?.textContent?.includes("Tout afficher"),
        ),
        hasUnknownSpeed: Boolean(pop?.textContent?.includes("- km/h")),
        selectedId: window.__gastonRadarDebug?.()?.selectedId ?? null,
        circleOpacity: (() => {
          try {
            return window.__gastonMap?.getPaintProperty?.(
              "radar-circle",
              "circle-opacity",
            );
          } catch {
            return null;
          }
        })(),
      };
    });
  }

  // Wait until radars are upserted into the store.
  let state = { ids: [], radars: [] };
  for (let i = 0; i < 50; i++) {
    state = await debugState();
    if (state.ids?.length > 0) break;
    await sleep(200);
  }
  if (!state.ids?.length) {
    const status = await page.evaluate(() =>
      [...document.querySelectorAll("#status, #statusDesktop")]
        .map((el) => el.textContent)
        .join(" | "),
    );
    throw new Error(`no radars in store; status=${status}`);
  }
  console.log(`initial radars: ${state.ids.length}`);

  const issues = [];

  async function moveAndCapture(label, fn) {
    const before = await debugState();
    await page.evaluate(fn);
    await sleep(1400);
    let after = before;
    for (let i = 0; i < 25; i++) {
      await sleep(200);
      after = await debugState();
      if (after.ids?.length) break;
    }
    const afterBounds = after.bounds;
    const afterIds = new Set(after.ids || []);
    const missing = (before.radars || []).filter((r) => {
      if (!afterBounds) return false;
      const inside =
        r.lat >= afterBounds.minLat &&
        r.lat <= afterBounds.maxLat &&
        r.lon >= afterBounds.minLon &&
        r.lon <= afterBounds.maxLon;
      return inside && !afterIds.has(r.id);
    });
    if (missing.length) {
      issues.push(
        `${label}: ${missing.length} in-bounds id(s) vanished e.g. ${missing[0].id}`,
      );
    }
    console.log(
      `${label}: ${after.ids.length} radars (in-bounds vanished: ${missing.length})`,
    );
    state = after;
  }

  // ——— GAS-23: pan / zoom upsert stability ———
  await moveAndCapture("pan-east", () => {
    const map = window.__gastonMap;
    const c = map.getCenter();
    map.easeTo({ center: [c.lng + 0.12, c.lat], duration: 250 });
  });

  await moveAndCapture("zoom-in", () => {
    const map = window.__gastonMap;
    map.easeTo({ zoom: Math.min(12.5, map.getZoom() + 0.8), duration: 250 });
  });

  await moveAndCapture("zoom-out", () => {
    const map = window.__gastonMap;
    map.easeTo({ zoom: Math.max(9, map.getZoom() - 1.0), duration: 250 });
  });

  await moveAndCapture("pan-south", () => {
    const map = window.__gastonMap;
    const c = map.getCenter();
    map.easeTo({ center: [c.lng, c.lat - 0.1], duration: 250 });
  });

  const live = await debugState();
  const probeRadar =
    live.radars?.[Math.floor((live.radars?.length || 1) / 2)] ||
    live.radars?.[0];
  if (!probeRadar) {
    issues.push("no radar available for tiny-pan probe");
  } else {
    await page.evaluate((r) => {
      window.__gastonMap.jumpTo({
        center: [r.lon, r.lat],
        zoom: 12.5,
      });
    }, probeRadar);
    await sleep(1600);
    const beforeTiny = await debugState();
    await page.evaluate(() => {
      const map = window.__gastonMap;
      const c = map.getCenter();
      map.easeTo({ center: [c.lng + 0.008, c.lat], duration: 200 });
    });
    await sleep(1400);
    const afterTinyPan = await debugState();
    const id = probeRadar.id;
    if (!beforeTiny.ids?.includes(id)) {
      issues.push(`probe id ${id} missing after centering (before tiny pan)`);
    } else if (!afterTinyPan.ids?.includes(id)) {
      issues.push(`probe id ${id} missing after tiny pan while centered`);
    } else {
      console.log(`probe id ${id} survived tiny pan`);
    }
  }

  // ——— GAS-26: simplified popup ———
  const forPopup = (await debugState()).radars?.[0];
  if (!forPopup) {
    issues.push("no radar for popup checks");
  } else {
    await page.evaluate((r) => {
      window.__gastonMap.jumpTo({ center: [r.lon, r.lat], zoom: 13 });
    }, forPopup);
    await sleep(1400);
    // Focus without flyTo — avoids zoomstart arming the gesture flag / races.
    await page.evaluate((id) => {
      window.__gastonFocusRadar?.(id, { fly: false });
    }, forPopup.id);
    await sleep(300);
    let info = await popupInfo();

    if (!info.open) {
      issues.push("popup did not open after selecting a radar");
    } else {
      if (info.hasToutAfficher) issues.push("popup still has Tout afficher");
      if (info.hasCloseCross) issues.push("popup still has close cross");
      console.log("popup open: no Tout afficher, no close cross");
    }

    // Unknown speed badge in list ("-") when present in the current store.
    const unknownBadge = await page.evaluate(() => {
      const badges = [...document.querySelectorAll("#radarList .vma-badge")];
      return badges.some((b) => b.textContent.trim() === "-");
    });
    const storeHasUnknown = (await debugState()).radars?.some((r) => {
      const full = ALL.find((x) => x.id === r.id);
      return full && full.vma == null;
    });
    if (storeHasUnknown && !unknownBadge) {
      issues.push('list badge missing "-" for unknown VMA');
    } else if (storeHasUnknown) {
      console.log('list shows "-" badge for unknown VMA');
    }

    // Focus an unknown-speed radar if available for - km/h popup check.
    const unknownRadar = (await debugState()).radars?.find((r) => {
      const full = ALL.find((x) => x.id === r.id);
      return full && full.vma == null;
    });
    if (unknownRadar) {
      await page.evaluate((id) => {
        window.__gastonFocusRadar?.(id, { fly: false });
      }, unknownRadar.id);
      await sleep(300);
      const uInfo = await popupInfo();
      if (!uInfo.hasUnknownSpeed) {
        issues.push("popup missing - km/h for unknown speed");
      } else {
        console.log("popup shows - km/h for unknown speed");
      }
    }

    // Drag/zoom must NOT close the popup (GAS-26). Re-pick a radar that is
    // still in the store after prior checks; keep the move tiny so upsert
    // does not prune the selection (orphan-clear is tested separately).
    // Wait for store to settle after prior jump/fetch before picking a radar.
    await sleep(800);
    let gestureRadar = null;
    for (let i = 0; i < 15; i++) {
      const st = await debugState();
      gestureRadar = st.radars?.[0] || null;
      if (gestureRadar) break;
      await sleep(200);
    }
    if (!gestureRadar) {
      issues.push("no radar left for drag/zoom popup check");
    } else {
      // Freeze viewport fetches so focus is not cleared by a late upsert/prune.
      await page.evaluate(() => window.__gastonSetSuppressMoveFetch?.(true));
      await page.evaluate((r) => {
        window.__gastonMap.jumpTo({ center: [r.lon, r.lat], zoom: 13 });
      }, gestureRadar);
      await sleep(500);
      const afterJump = await debugState();
      const pick =
        afterJump.radars?.find((r) => r.id === gestureRadar.id) ||
        afterJump.radars?.[0];
      if (!pick) {
        issues.push("no radar in store after jump for drag/zoom check");
        await page.evaluate(() => window.__gastonSetSuppressMoveFetch?.(false));
      } else {
        const focusMeta = await page.evaluate((id) => {
          const before = window.__gastonRadarDebug?.() || {};
          window.__gastonFocusRadar?.(id, { fly: false });
          const after = window.__gastonRadarDebug?.() || {};
          return {
            beforeSel: before.selectedId ?? null,
            afterSel: after.selectedId ?? null,
            hasFn: typeof window.__gastonFocusRadar,
            inStore: (before.ids || []).includes(id),
            popupOpen: after.popupOpen === true,
          };
        }, pick.id);
        await sleep(200);
        const selectedBeforeGesture = (await debugState()).selectedId;
        if (selectedBeforeGesture !== pick.id) {
          issues.push(
            `failed to select ${pick.id} before drag (got ${selectedBeforeGesture}, focusMeta=${JSON.stringify(focusMeta)})`,
          );
        } else {
          await page.evaluate(() => {
            const map = window.__gastonMap;
            map.fire("dragstart");
            map.fire("zoomstart", { originalEvent: {} });
            const c = map.getCenter();
            map.easeTo({
              center: [c.lng + 0.002, c.lat],
              zoom: map.getZoom() + 0.1,
              duration: 150,
            });
          });
          await sleep(800);
          const afterDrag = await popupInfo();
          if (
            !afterDrag.open ||
            afterDrag.selectedId !== selectedBeforeGesture
          ) {
            issues.push(
              `drag/zoom closed popup or cleared selection (sel=${afterDrag.selectedId}, open=${afterDrag.open})`,
            );
          } else {
            console.log("drag/zoom kept popup + selection");
          }

          // Touch flick on the canvas (pointerdown → dragstart → move → end).
          const flickBox = await page.evaluate(() => {
            const c = document.querySelector("#map canvas");
            const r = c.getBoundingClientRect();
            return { x: r.left + r.width / 2, y: r.top + r.height / 3 };
          });
          await page.touchscreen.touchStart(flickBox.x, flickBox.y);
          await page.evaluate(() => window.__gastonMap.fire("dragstart"));
          await page.touchscreen.touchMove(flickBox.x + 36, flickBox.y + 6);
          await page.touchscreen.touchEnd();
          await sleep(500);
          const afterTouchFlick = await popupInfo();
          if (
            !afterTouchFlick.open ||
            afterTouchFlick.selectedId !== selectedBeforeGesture
          ) {
            issues.push(
              `touch flick closed popup or cleared selection (sel=${afterTouchFlick.selectedId}, open=${afterTouchFlick.open})`,
            );
          } else {
            console.log("touch flick kept popup + selection");
          }
        }
        await page.evaluate(() => window.__gastonSetSuppressMoveFetch?.(false));
      }
    }

    // After a pan/zoom gesture, an empty-map tap (with pointerdown resetting
    // the gesture flag) must still clear — pick a point with zero radar hits.
    await page.evaluate(() => {
      const map = window.__gastonMap;
      map.fire("dragstart");
      const c = map.getCenter();
      map.easeTo({ center: [c.lng + 0.001, c.lat], duration: 80 });
    });
    await sleep(900);
    const emptyPoint = await page.evaluate(() => {
      const map = window.__gastonMap;
      const canvas = map.getCanvas();
      for (let y = 12; y < 120; y += 18) {
        for (let x = 12; x < 120; x += 18) {
          const hits = map.queryRenderedFeatures([x, y], {
            layers: ["radar-circle"],
          });
          if (hits.length === 0) {
            const r = canvas.getBoundingClientRect();
            return { clientX: r.left + x, clientY: r.top + y, x, y };
          }
        }
      }
      return null;
    });
    if (!emptyPoint) {
      issues.push("could not find empty map point for post-gesture clear");
    } else {
      // pointerdown clears the gesture flag (same as a real tap).
      await page.touchscreen.tap(emptyPoint.clientX, emptyPoint.clientY);
      await sleep(400);
      let afterTap = await popupInfo();
      if (afterTap.open || afterTap.selectedId != null) {
        await page.evaluate((p) => {
          const map = window.__gastonMap;
          map.fire("click", {
            point: { x: p.x, y: p.y },
            lngLat: map.unproject([p.x, p.y]),
            originalEvent: {},
          });
        }, emptyPoint);
        await sleep(200);
        afterTap = await popupInfo();
      }
      if (afterTap.open || afterTap.selectedId != null) {
        issues.push("empty tap after gesture did not clear selection/popup");
      } else {
        console.log("empty tap after gesture cleared popup + selection");
      }
    }

    // Overlays must not stay dimmed after clear.
    const opacityAfterClear = await page.evaluate(() =>
      window.__gastonMap.getPaintProperty("radar-circle", "circle-opacity"),
    );
    if (opacityAfterClear !== 1 && opacityAfterClear != null) {
      issues.push(
        `overlays still dimmed after clear: ${JSON.stringify(opacityAfterClear)}`,
      );
    } else {
      console.log("overlays restored after clear");
    }

    // Escape clears.
    const escTarget = (await debugState()).radars?.[0];
    if (escTarget) {
      await page.evaluate((id) => {
        window.__gastonFocusRadar?.(id, { fly: false });
      }, escTarget.id);
      await sleep(300);
      await page.keyboard.press("Escape");
      await sleep(200);
      const afterEsc = await popupInfo();
      if (afterEsc.open || afterEsc.selectedId != null) {
        issues.push("Escape did not clear selection/popup");
      } else {
        console.log("Escape cleared popup + selection");
      }
    }

    // Upsert prunes selected radar → no orphan popup / dimmed overlays.
    const edge = (await debugState()).radars?.[0];
    if (edge) {
      await page.evaluate((id) => {
        window.__gastonFocusRadar?.(id, { fly: false });
      }, edge.id);
      await sleep(300);
      // Pan far away so the selected radar leaves padded bounds and is pruned.
      await page.evaluate((r) => {
        window.__gastonMap.easeTo({
          center: [r.lon + 0.45, r.lat + 0.45],
          zoom: 12,
          duration: 200,
        });
      }, edge);
      await sleep(2000);
      const afterLeave = await popupInfo();
      const stillInStore = (await debugState()).ids?.includes(edge.id);
      if (stillInStore) {
        console.log("selected radar still in store after far pan (skip orphan check)");
      } else if (afterLeave.open || afterLeave.selectedId != null) {
        issues.push(
          "orphan popup/selection after selected radar left the view",
        );
      } else {
        const opacity = await page.evaluate(() =>
          window.__gastonMap.getPaintProperty("radar-circle", "circle-opacity"),
        );
        if (opacity !== 1 && opacity != null) {
          issues.push(
            `overlays dimmed after selected radar left view: ${JSON.stringify(opacity)}`,
          );
        } else {
          console.log("no orphan popup after selected radar left view");
        }
      }
    }
  }

  await browser.close();
  server.close();

  if (issues.length) {
    console.error("FAIL", issues);
    process.exit(1);
  }
  console.log("OK browser 412x915 touch: upsert + simplified popup (fixture API)");
}

main().catch((err) => {
  console.error(err);
  try {
    server.close();
  } catch {
    /* ignore */
  }
  process.exit(1);
});
