/**
 * fetch + JSON with AbortSignal timeout and typed error helpers.
 */
import { readResponseJson, responseErrorMessage } from "./httpJson.js";

export const DEFAULT_FETCH_TIMEOUT_MS = 12_000;

function looksLikeHtml(s) {
  return typeof s === "string" && /^\s*</.test(s) && /<\/?[a-z]/i.test(s);
}

function cleanMessage(data, status = 0) {
  const raw = responseErrorMessage(data, "");
  if (looksLikeHtml(raw) || looksLikeHtml(data?.raw) || looksLikeHtml(data?.message)) {
    if (status === 404) {
      return "API indisponible (404). Sur Pages, /api/* est servi par Functions.";
    }
    return status ? `Réponse non JSON (HTTP ${status}).` : "Réponse non JSON.";
  }
  return raw;
}

/**
 * @param {unknown} data
 * @param {number} [status]
 */
export function classifyLoadError(data, status = 0) {
  const code =
    (typeof data?.error === "string" && data.error) ||
    data?.error?.code ||
    data?.code ||
    "";
  const msg = cleanMessage(data, status);
  if (
    code === "d1_quota_exceeded" ||
    status === 503 ||
    /Quota D1|7500|row read|d1_quota/i.test(msg)
  ) {
    return {
      kind: "d1_quota",
      title: "Quota D1 atteint",
      message:
        msg && !/Quota D1|7500|row read|d1_quota/i.test(msg)
          ? msg
          : "Quota D1 gratuit atteint — données de retour à 01:00 (Paris).",
    };
  }
  if (code === "access_jwt_missing" || status === 401) {
    return {
      kind: "auth",
      title: "Connexion requise",
      message: msg || "Connectez-vous via Cloudflare Access pour continuer.",
    };
  }
  if (code === "AbortError" || /aborted|timeout|délai|Timed out/i.test(msg)) {
    return {
      kind: "timeout",
      title: "Délai dépassé",
      message: "La requête a pris trop de temps. Réessayez.",
    };
  }
  if (/pas encore génér|pending-manifest|no manifest|pas de manifeste/i.test(msg)) {
    return {
      kind: "empty",
      title: "Statistiques pas encore générées",
      message:
        "Première génération des tuiles R2 après 01:00 (Paris), ou workflow Radar tiles (R2).",
    };
  }
  if (status === 404) {
    return {
      kind: "error",
      title: "Chargement impossible",
      message: msg || "API indisponible (404).",
    };
  }
  return {
    kind: "error",
    title: "Chargement impossible",
    message: msg || (status ? `HTTP ${status}` : "Erreur inconnue"),
  };
}

/**
 * @param {string} url
 * @param {RequestInit & { timeoutMs?: number }} [opts]
 */
export async function fetchJson(url, opts = {}) {
  const { timeoutMs = DEFAULT_FETCH_TIMEOUT_MS, signal, ...rest } = opts;
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  const onOuterAbort = () => ctrl.abort();
  if (signal) {
    if (signal.aborted) ctrl.abort();
    else signal.addEventListener("abort", onOuterAbort, { once: true });
  }
  try {
    const res = await fetch(url, {
      ...rest,
      signal: ctrl.signal,
    });
    const data = await readResponseJson(res);
    return { res, data, ok: res.ok };
  } catch (err) {
    if (err?.name === "AbortError") {
      const data = {
        ok: false,
        code: "AbortError",
        message: "Délai dépassé",
      };
      return {
        res: null,
        data,
        ok: false,
        aborted: true,
      };
    }
    throw err;
  } finally {
    clearTimeout(timer);
    if (signal) signal.removeEventListener("abort", onOuterAbort);
  }
}
