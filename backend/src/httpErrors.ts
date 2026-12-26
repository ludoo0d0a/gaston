/**
 * Map uncaught Worker / D1 failures to JSON responses.
 * Cloudflare edge returns plain text "error code: 1101" when fetch() throws —
 * wrapping handlers prevents that and keeps the map UI parseable.
 *
 * Keep this module free of relative imports so node:test can load it directly.
 */

export type ClassifiedError = {
  status: number;
  code: string;
  message: string;
  retry_after: number | null;
};

const D1_QUOTA_RE =
  /daily row (?:read|write) limit|code:\s*7500|D1_ERROR.*7500|row read limit|storage limit exceeded|Exceeded maximum.*size/i;

const D1_GENERIC_RE = /D1_ERROR|D1 database|SQLITE_|^Error:\s*D1\b/i;

function nextUtcMidnight(now: Date = new Date()): Date {
  return new Date(
    Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1),
  );
}

function formatParis(isoOrDate: string | Date): string {
  const d = typeof isoOrDate === "string" ? new Date(isoOrDate) : isoOrDate;
  return new Intl.DateTimeFormat("fr-FR", {
    timeZone: "Europe/Paris",
    dateStyle: "short",
    timeStyle: "short",
  }).format(d);
}

/** Seconds until next 00:00 UTC (D1 Free daily reset). */
export function secondsUntilUtcMidnight(now: Date = new Date()): number {
  const reset = nextUtcMidnight(now);
  return Math.max(1, Math.ceil((reset.getTime() - now.getTime()) / 1000));
}

export function classifyWorkerError(
  err: unknown,
  now: Date = new Date(),
): ClassifiedError {
  const raw =
    err instanceof Error
      ? `${err.message}${err.cause != null ? ` ${String(err.cause)}` : ""}`
      : String(err ?? "unknown");
  const msg = raw.trim() || "unknown error";

  if (D1_QUOTA_RE.test(msg) || /\b7500\b/.test(msg)) {
    const retry = secondsUntilUtcMidnight(now);
    const paris = formatParis(nextUtcMidnight(now));
    return {
      status: 503,
      code: "d1_quota_exceeded",
      message: `Quota D1 gratuit atteint — données de retour à ${paris} (Paris)`,
      retry_after: retry,
    };
  }

  if (D1_GENERIC_RE.test(msg)) {
    return {
      status: 503,
      code: "d1_unavailable",
      message: "Base D1 temporairement indisponible. Réessayez dans un instant.",
      retry_after: 60,
    };
  }

  return {
    status: 500,
    code: "internal_error",
    message: msg.slice(0, 400),
    retry_after: null,
  };
}

/** JSON error Response; includes Retry-After for quota / transient D1. */
export function workerErrorResponse(
  err: unknown,
  now: Date = new Date(),
): Response {
  const c = classifyWorkerError(err, now);
  const headers: Record<string, string> = {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
  };
  if (c.retry_after != null) {
    headers["retry-after"] = String(c.retry_after);
  }
  const body = {
    error: {
      code: c.code,
      message: c.message,
    },
    code: c.code,
    message: c.message,
    retry_after: c.retry_after,
    reset_at_utc:
      c.code === "d1_quota_exceeded"
        ? nextUtcMidnight(now).toISOString()
        : undefined,
    reset_at_paris:
      c.code === "d1_quota_exceeded"
        ? formatParis(nextUtcMidnight(now))
        : undefined,
  };
  return new Response(JSON.stringify(body), {
    status: c.status,
    headers,
  });
}

/** Narrow helper when callers already have a code/message (no throw). */
export function d1QuotaExceededResponse(now: Date = new Date()): Response {
  return workerErrorResponse(
    new Error("D1 daily row read limit exceeded (code: 7500)"),
    now,
  );
}
