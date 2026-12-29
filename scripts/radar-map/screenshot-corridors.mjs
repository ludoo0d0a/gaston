#!/usr/bin/env node
/**
 * Phone screenshots (412×915) of the radar map with curved-road corridor fixtures.
 * Light + dark. Does not call the Access-gated Worker.
 *
 * Usage:
 *   node scripts/radar-map/screenshot-corridors.mjs
 *   OUT_DIR=/opt/cursor/artifacts node scripts/radar-map/screenshot-corridors.mjs
 */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";
import { buildParisDemoFixture } from "../../website/radar-map/lib/parisCorridorFixture.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "../../website/radar-map");
const OUT = process.env.OUT_DIR || path.resolve("/opt/cursor/artifacts");
const PORT = Number(process.env.PORT || 8766);
const CHROME =
  process.env.CHROME_PATH ||
  process.env.PUPPETEER_EXECUTABLE_PATH ||
  "/usr/bin/google-chrome-stable";

const FIXTURE = buildParisDemoFixture();
/** Reproduce the #449 bug: approaches present, corridors omitted from JSON. */
const FIXTURE_NO_CORRIDORS = {
  ...FIXTURE,
  danger_corridors: [],
};

const MIME = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".mjs": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".ico": "image/x-icon",
  ".webmanifest": "application/manifest+json",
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
  res.writeHead(200, {
    "Content-Type": MIME[ext] || "application/octet-stream",
  });
  fs.createReadStream(file).pipe(res);
}

const server = http.createServer((req, res) => {
  const u = new URL(req.url || "/", `http://127.0.0.1:${PORT}`);
  if (u.pathname === "/api/radar-map") {
    res.writeHead(200, {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
    });
    res.end(JSON.stringify(FIXTURE_NO_CORRIDORS));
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

async function waitForCorridors(page) {
  await page.waitForFunction(
    () => {
      const map = window.__gastonRadarMap;
      if (!map?.getSource) return false;
      const src = map.getSource("danger-zones");
      const data = src?._data || src?._options?.data;
      const feats = data?.features || [];
      return (
        feats.length >= 3 &&
        feats.every((f) => f.properties?.kind === "corridor")
      );
    },
    { timeout: 60_000 },
  );
}

async function inspect(page) {
  return page.evaluate(() => {
    const map = window.__gastonRadarMap;
    const danger = map.getSource("danger-zones")._data?.features || [];
    const radars = map.getSource("radars")._data?.features || [];
    const approaches = map.getSource("approaches")._data?.features || [];
    return {
      dangerKinds: danger.map((f) => f.properties?.kind),
      radarIds: radars.map((f) => f.properties?.id),
      approachCount: approaches.length,
    };
  });
}

async function capture(page, theme, outName) {
  // Seed theme on the origin before the map boot script reads localStorage.
  await page.goto(`http://127.0.0.1:${PORT}/about.html`, {
    waitUntil: "domcontentloaded",
    timeout: 30_000,
  });
  await page.evaluate((t) => {
    localStorage.setItem("gaston-theme", t);
  }, theme);
  // api=/api forces same-origin fixture proxy (localhost otherwise defaults to :8787).
  await page.goto(
    `http://127.0.0.1:${PORT}/?lat=48.8625&lon=2.3485&zoom=14&api=/api`,
    { waitUntil: "networkidle2", timeout: 90_000 },
  );
  await page.waitForFunction(() => window.__gastonRadarMap?.loaded?.() === true, {
    timeout: 60_000,
  });
  await waitForCorridors(page);
  await sleep(3000);
  const kinds = await inspect(page);
  console.log(theme, kinds);
  if (kinds.dangerKinds.some((k) => k === "disc_fallback")) {
    throw new Error("disc_fallback still present on map");
  }
  if (
    kinds.dangerKinds.length !== 3 ||
    !kinds.dangerKinds.every((k) => k === "corridor")
  ) {
    throw new Error(`unexpected danger kinds: ${JSON.stringify(kinds)}`);
  }
  if (kinds.radarIds.length !== 4 || !kinds.radarIds.includes("demo_nopath")) {
    throw new Error(`expected 4 pins incl. demo_nopath, got ${kinds.radarIds}`);
  }
  fs.mkdirSync(OUT, { recursive: true });
  const file = path.join(OUT, outName);
  await page.screenshot({ path: file, fullPage: false });
  console.log("wrote", file);
  return file;
}

async function main() {
  await new Promise((resolve) => server.listen(PORT, "127.0.0.1", resolve));
  console.log(`fixture server http://127.0.0.1:${PORT}`);

  const require = createRequire(import.meta.url);
  let puppeteer;
  try {
    puppeteer = require("/tmp/node_modules/puppeteer-core");
  } catch {
    try {
      puppeteer = require("puppeteer-core");
    } catch {
      console.error("Installing puppeteer-core into /tmp/node_modules…");
      const { execSync } = await import("node:child_process");
      execSync("npm install --prefix /tmp puppeteer-core@23", {
        stdio: "inherit",
      });
      puppeteer = require("/tmp/node_modules/puppeteer-core");
    }
  }

  const browser = await puppeteer.launch({
    executablePath: CHROME,
    headless: true,
    args: [
      "--no-sandbox",
      "--disable-gpu",
      "--disable-dev-shm-usage",
      "--window-size=412,915",
    ],
    defaultViewport: {
      width: 412,
      height: 915,
      deviceScaleFactor: 2,
      isMobile: true,
    },
  });

  const page = await browser.newPage();
  page.on("console", (m) => {
    if (m.type() === "error") console.log("console.error:", m.text());
  });
  page.on("pageerror", (e) => console.log("pageerror:", e.message));
  page.on("requestfailed", (r) => {
    const u = r.url();
    if (/maplibre|demotiles|tile|openstreetmap|unpkg/i.test(u)) {
      console.log("requestfailed:", u, r.failure()?.errorText);
    }
  });

  const files = [];
  files.push(await capture(page, "light", "gas25-mobile-412x915-light.png"));
  files.push(await capture(page, "dark", "gas25-mobile-412x915-dark.png"));

  await browser.close();
  server.close();
  console.log("done", files);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
