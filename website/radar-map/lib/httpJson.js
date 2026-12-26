/**
 * Read a fetch Response body once (text → JSON.parse).
 * Avoids "body stream already read" from res.json().catch(() => res.text()).
 */

/** Prefer a human message from Worker / proxy error shapes. */
export function responseErrorMessage(data, fallback = "Erreur") {
  if (!data || typeof data !== "object") return fallback;
  if (typeof data.message === "string" && data.message.trim()) return data.message.trim();
  if (typeof data.error === "string" && data.error.trim()) return data.error.trim();
  if (data.error && typeof data.error === "object") {
    const nested = data.error.message;
    if (typeof nested === "string" && nested.trim()) return nested.trim();
    if (typeof data.error.code === "string" && data.error.code.trim()) {
      return data.error.code.trim();
    }
  }
  if (typeof data.raw === "string" && data.raw.trim()) {
    const raw = data.raw.trim();
    // Never surface HTML error pages in the UI.
    if (/^\s*</.test(raw)) return fallback || `HTTP ${data.status || ""}`.trim();
    return raw.slice(0, 400);
  }
  return fallback;
}

/**
 * @param {Response} res
 * @returns {Promise<object>}
 */
export async function readResponseJson(res) {
  const text = await res.text();
  if (!text) {
    return {
      ok: res.ok,
      status: res.status,
      message: res.ok ? "" : `HTTP ${res.status} (corps vide)`,
    };
  }
  try {
    const data = JSON.parse(text);
    if (data && typeof data === "object" && data.message == null) {
      const msg = responseErrorMessage(data, "");
      if (msg) data.message = msg;
    }
    return data;
  } catch {
    const snippet = text.slice(0, 400);
    const isHtml = /^\s*</.test(snippet);
    return {
      ok: false,
      status: res.status,
      message: isHtml
        ? `HTTP ${res.status} (réponse HTML)`
        : snippet,
      raw: isHtml ? undefined : snippet,
    };
  }
}
