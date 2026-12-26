/**
 * fetch + JSON with AbortSignal timeout and typed error helpers.
 */
import { readResponseJson, responseErrorMessage } from "./httpJson.js";

export const DEFAULT_FETCH_TIMEOUT_MS = 12_000;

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
  const msg = responseErrorMessage(data, "");
  if (
    code === "d1_quota_exceeded" ||
    status === 503 ||
    /Quota D1|7500|row read|d1_quota/i.test(msg)
  ) {
    return {
      kind: "d1_quota",
      title: "Quota D1 atteint",
      message:
        msg ||
        "Quota D1 gratuit atteint — données de retour à 01:00 (Paris).",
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
