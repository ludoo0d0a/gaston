#!/usr/bin/env node
/**
 * Phone-viewport pan/zoom stability check against a fixture /api/radar-map.
 * Does not call the authenticated Worker (Access-gated).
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
  // Disable SW noise in the harness.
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
  console.log(`fixture server http://127.0.0.1:${PORT}`);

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
      `--window-size=390,844`,
    ],
    defaultViewport: { width: 390, height: 844, deviceScaleFactor: 2, isMobile: true },
  });

  const page = await browser.newPage();
  page.on("console", (m) => {
    if (m.type() === "error") console.log("console.error:", m.text());
  });
  page.on("pageerror", (e) => console.log("pageerror:", e.message));
  page.on("requestfailed", (r) =>
    console.log("requestfailed:", r.url(), r.failure()?.errorText),
  );

  // api=/api forces the same-origin fixture proxy (localhost otherwise defaults to :8787).
  const url =
    `http://127.0.0.1:${PORT}/?lat=49.25&lon=5.85&radius_km=15&dev=1&debug=1&api=/api`;
  await page.goto(url, { waitUntil: "networkidle0", timeout: 60_000 });

  async function debugState() {
    return page.evaluate(() => window.__gastonRadarDebug?.() || { ids: [], radars: [] });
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

  const snapshots = [{ label: "initial", state }];
  const issues = [];

  async function moveAndCapture(label, fn) {
    const before = await debugState();
    await page.evaluate(fn);
    // Debounce 450ms + network
    await sleep(1400);
    let after = before;
    for (let i = 0; i < 25; i++) {
      await sleep(200);
      after = await debugState();
      if (after.ids?.length) break;
    }
    const afterBounds = after.bounds;
    const afterIds = new Set(after.ids || []);
    // Every radar that was shown before and still lies in the new bounds
    // must still be present (GAS-23 no-blink invariant).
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
    snapshots.push({ label, state: after, missing });
    console.log(
      `${label}: ${after.ids.length} radars (in-bounds vanished: ${missing.length})`,
    );
    state = after;
  }

  await moveAndCapture("pan-east", () => {
    const map = window.__gastonMap;
    const c = map.getCenter();
    map.easeTo({ center: [c.lng + 0.12, c.lat], duration: 250 });
  });

  await moveAndCapture("zoom-in", () => {
    const map = window.__gastonMap;
    map.easeTo({ zoom: map.getZoom() + 1.2, duration: 250 });
  });

  await moveAndCapture("zoom-out", () => {
    const map = window.__gastonMap;
    map.easeTo({ zoom: Math.max(8.5, map.getZoom() - 1.5), duration: 250 });
  });

  await moveAndCapture("pan-south", () => {
    const map = window.__gastonMap;
    const c = map.getCenter();
    map.easeTo({ center: [c.lng, c.lat - 0.1], duration: 250 });
  });

  // Strong check: pick a radar and ensure a tiny pan that keeps it in-bounds
  // never drops it from the store.
  // Use a radar still present after the sequence (not the initial snapshot).
  const live = await debugState();
  const probeRadar =
    live.radars?.[Math.floor((live.radars?.length || 1) / 2)] ||
    live.radars?.[0];
  if (!probeRadar) {
    issues.push("no radar available for tiny-pan probe");
  } else {
    await page.evaluate(
      (r) => {
        window.__gastonMap.jumpTo({
          center: [r.lon, r.lat],
          zoom: 12.5,
        });
      },
      probeRadar,
    );
    await sleep(1600);
    const beforeTiny = await debugState();
    await page.evaluate(() => {
      const map = window.__gastonMap;
      const c = map.getCenter();
      // ~800 m east — probe at center stays well inside padded bounds.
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

  await browser.close();
  server.close();

  if (issues.length) {
    console.error("FAIL", issues);
    process.exit(1);
  }
  console.log("OK browser pan/zoom stability (fixture API)");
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
