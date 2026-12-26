/**
 * IndexedDB tile cache for radar-map payloads.
 * Keyed by geohash-5 (map center) + dataset version (+ optional provider).
 */
import { encodeGeohash } from "./geohash.js";

const DB_NAME = "gaston-radar-map";
const DB_VERSION = 1;
const STORE = "tiles";

/** @typedef {{ key: string, etag: string, version: string, savedAt: number, data: object }} TileRecord */

function openDb() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE)) {
        db.createObjectStore(STORE, { keyPath: "key" });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error || new Error("idb open failed"));
  });
}

export function tileKey(lat, lon, version, provider = "") {
  const gh = encodeGeohash(lat, lon, 5);
  return `${gh}|v=${version || "unknown"}|p=${provider || ""}`;
}

/**
 * @returns {Promise<TileRecord|null>}
 */
export async function getTile(lat, lon, version, provider = "") {
  try {
    const db = await openDb();
    const key = tileKey(lat, lon, version, provider);
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(STORE, "readonly");
      const req = tx.objectStore(STORE).get(key);
      req.onsuccess = () => resolve(req.result || null);
      req.onerror = () => reject(req.error);
    });
  } catch {
    return null;
  }
}

/** Latest tile near this geohash regardless of version (stale fallback). */
export async function getAnyTileNear(lat, lon, provider = "") {
  try {
    const db = await openDb();
    const prefix = encodeGeohash(lat, lon, 5);
    return await new Promise((resolve, reject) => {
      const tx = db.transaction(STORE, "readonly");
      const req = tx.objectStore(STORE).getAll();
      req.onsuccess = () => {
        const rows = (req.result || []).filter(
          (r) =>
            String(r.key).startsWith(prefix) &&
            String(r.key).includes(`|p=${provider || ""}`),
        );
        rows.sort((a, b) => (b.savedAt || 0) - (a.savedAt || 0));
        resolve(rows[0] || null);
      };
      req.onerror = () => reject(req.error);
    });
  } catch {
    return null;
  }
}

export async function putTile(lat, lon, version, provider, etag, data) {
  try {
    const db = await openDb();
    const record = {
      key: tileKey(lat, lon, version, provider),
      etag: etag || "",
      version: version || "",
      savedAt: Date.now(),
      data,
    };
    await new Promise((resolve, reject) => {
      const tx = db.transaction(STORE, "readwrite");
      tx.objectStore(STORE).put(record);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } catch {
    /* private mode / quota */
  }
}
