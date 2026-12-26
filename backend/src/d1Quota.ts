/**
 * Cloudflare D1 Free quota via GraphQL Analytics API.
 * Cached ~5 min so admin page refreshes do not burn analytics calls.
 *
 * Token: CF_ANALYTICS_TOKEN (Account Analytics: Read), synced from
 * CLOUDFLARE_RADAR_API_TOKEN by the Pages/Worker deploy workflow.
 */

export const D1_FREE_LIMITS = {
  rowsReadDay: 5_000_000,
  rowsWrittenDay: 100_000,
  storageBytesDb: 500 * 1024 * 1024,
  storageBytesAccount: 5 * 1024 * 1024 * 1024,
} as const;

export const D1_QUOTA_CACHE_TTL_MS = 5 * 60 * 1000;
export const D1_QUOTA_WARN_RATIO = 0.8;

export type QuotaState = "ok" | "warning" | "blocked";

export type D1DayUsage = {
  date: string;
  rows_read: number;
  rows_written: number;
  rows_read_pct: number;
  rows_written_pct: number;
  state: QuotaState;
};

export type D1QuotaOk = {
  ok: true;
  plan: "free";
  cached: boolean;
  cache_ttl_s: number;
  fetched_at: string;
  reset_at_utc: string;
  reset_at_paris: string;
  limits: {
    rows_read_day: number;
    rows_written_day: number;
    storage_bytes_db: number;
    storage_bytes_account: number;
  };
  today: D1DayUsage;
  storage: {
    database_id: string;
    database_name: string;
    bytes: number;
    pct_db: number;
    account_bytes: number;
    pct_account: number;
    state: QuotaState;
  };
  history: D1DayUsage[];
};

export type D1QuotaErr = {
  ok: false;
  error: string;
  message: string;
  cached?: boolean;
  fetched_at?: string;
};

export type D1QuotaResponse = D1QuotaOk | D1QuotaErr;

type CacheEntry = { at: number; payload: D1QuotaOk };

let memoryCache: CacheEntry | null = null;

/** Exported for tests. */
export function clearD1QuotaCache(): void {
  memoryCache = null;
}

export function quotaState(pct: number): QuotaState {
  if (pct >= 100) return "blocked";
  if (pct >= D1_QUOTA_WARN_RATIO * 100) return "warning";
  return "ok";
}

export function pctOf(used: number, limit: number): number {
  if (limit <= 0) return 0;
  return Math.min(999, Math.round((used / limit) * 1000) / 10);
}

export function utcDateString(d: Date): string {
  return d.toISOString().slice(0, 10);
}

/** Next calendar day 00:00 UTC. */
export function nextUtcMidnight(now: Date = new Date()): Date {
  return new Date(
    Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1),
  );
}

export function formatParis(isoOrDate: string | Date): string {
  const d = typeof isoOrDate === "string" ? new Date(isoOrDate) : isoOrDate;
  return new Intl.DateTimeFormat("fr-FR", {
    timeZone: "Europe/Paris",
    dateStyle: "short",
    timeStyle: "short",
  }).format(d);
}

function dayUsage(
  date: string,
  rowsRead: number,
  rowsWritten: number,
): D1DayUsage {
  const rows_read_pct = pctOf(rowsRead, D1_FREE_LIMITS.rowsReadDay);
  const rows_written_pct = pctOf(rowsWritten, D1_FREE_LIMITS.rowsWrittenDay);
  const state = worstState(
    quotaState(rows_read_pct),
    quotaState(rows_written_pct),
  );
  return {
    date,
    rows_read: rowsRead,
    rows_written: rowsWritten,
    rows_read_pct,
    rows_written_pct,
    state,
  };
}

export function worstState(...states: QuotaState[]): QuotaState {
  if (states.includes("blocked")) return "blocked";
  if (states.includes("warning")) return "warning";
  return "ok";
}

type GqlDay = {
  sum?: { rowsRead?: number; rowsWritten?: number };
  dimensions?: { date?: string };
};

type GqlStorage = {
  max?: { databaseSizeBytes?: number };
  dimensions?: { databaseId?: string };
};

const QUOTA_QUERY = `
query D1Quota(
  $accountTag: string!
  $start: Date!
  $end: Date!
  $storageStart: Time!
  $now: Time!
) {
  viewer {
    accounts(filter: { accountTag: $accountTag }) {
      daily: d1AnalyticsAdaptiveGroups(
        limit: 100
        filter: { date_geq: $start, date_leq: $end }
        orderBy: [date_ASC]
      ) {
        sum { rowsRead rowsWritten }
        dimensions { date }
      }
      storage: d1StorageAdaptiveGroups(
        limit: 100
        filter: { datetime_geq: $storageStart, datetime_leq: $now }
        orderBy: [datetime_DESC]
      ) {
        max { databaseSizeBytes }
        dimensions { databaseId }
      }
    }
  }
}
`;

async function fetchGraphQl(
  token: string,
  variables: Record<string, string>,
): Promise<{
  daily: GqlDay[];
  storage: GqlStorage[];
}> {
  const res = await fetch("https://api.cloudflare.com/client/v4/graphql", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify({ query: QUOTA_QUERY, variables }),
  });
  const text = await res.text();
  let body: {
    data?: {
      viewer?: {
        accounts?: Array<{ daily?: GqlDay[]; storage?: GqlStorage[] }>;
      };
    };
    errors?: Array<{ message?: string }>;
  };
  try {
    body = JSON.parse(text);
  } catch {
    throw new Error(`GraphQL non-JSON HTTP ${res.status}`);
  }
  if (!res.ok) {
    throw new Error(
      `GraphQL HTTP ${res.status}: ${body.errors?.[0]?.message || text.slice(0, 160)}`,
    );
  }
  if (body.errors?.length) {
    throw new Error(body.errors[0]?.message || "GraphQL error");
  }
  const account = body.data?.viewer?.accounts?.[0];
  return {
    daily: account?.daily ?? [],
    storage: account?.storage ?? [],
  };
}

/** Latest size per databaseId from adaptive storage groups. */
export function latestStorageByDb(
  rows: GqlStorage[],
): Map<string, number> {
  const out = new Map<string, number>();
  for (const row of rows) {
    const id = row.dimensions?.databaseId;
    if (!id) continue;
    if (out.has(id)) continue; // already have newer (orderBy datetime_DESC)
    out.set(id, Number(row.max?.databaseSizeBytes ?? 0));
  }
  return out;
}

function buildOk(
  daily: GqlDay[],
  storageRows: GqlStorage[],
  opts: {
    databaseId: string;
    databaseName: string;
    now: Date;
    cached: boolean;
  },
): D1QuotaOk {
  const byDate = new Map<string, { read: number; write: number }>();
  for (const row of daily) {
    const date = row.dimensions?.date;
    if (!date) continue;
    byDate.set(date, {
      read: Number(row.sum?.rowsRead ?? 0),
      write: Number(row.sum?.rowsWritten ?? 0),
    });
  }

  const history: D1DayUsage[] = [];
  for (let i = 6; i >= 0; i--) {
    const d = new Date(
      Date.UTC(
        opts.now.getUTCFullYear(),
        opts.now.getUTCMonth(),
        opts.now.getUTCDate() - i,
      ),
    );
    const key = utcDateString(d);
    const u = byDate.get(key) || { read: 0, write: 0 };
    history.push(dayUsage(key, u.read, u.write));
  }
  const today = history[history.length - 1]!;

  const byDb = latestStorageByDb(storageRows);
  const dbBytes = byDb.get(opts.databaseId) ?? 0;
  let accountBytes = 0;
  for (const b of byDb.values()) accountBytes += b;

  const pct_db = pctOf(dbBytes, D1_FREE_LIMITS.storageBytesDb);
  const pct_account = pctOf(accountBytes, D1_FREE_LIMITS.storageBytesAccount);
  const storageState = worstState(quotaState(pct_db), quotaState(pct_account));

  const reset = nextUtcMidnight(opts.now);
  return {
    ok: true,
    plan: "free",
    cached: opts.cached,
    cache_ttl_s: Math.round(D1_QUOTA_CACHE_TTL_MS / 1000),
    fetched_at: opts.now.toISOString(),
    reset_at_utc: reset.toISOString(),
    reset_at_paris: formatParis(reset),
    limits: {
      rows_read_day: D1_FREE_LIMITS.rowsReadDay,
      rows_written_day: D1_FREE_LIMITS.rowsWrittenDay,
      storage_bytes_db: D1_FREE_LIMITS.storageBytesDb,
      storage_bytes_account: D1_FREE_LIMITS.storageBytesAccount,
    },
    today,
    storage: {
      database_id: opts.databaseId,
      database_name: opts.databaseName,
      bytes: dbBytes,
      pct_db,
      account_bytes: accountBytes,
      pct_account,
      state: storageState,
    },
    history,
  };
}

export type D1QuotaEnv = {
  CF_ANALYTICS_TOKEN?: string;
  CF_ACCOUNT_ID?: string;
  CLOUDFLARE_ACCOUNT_ID?: string;
  D1_DATABASE_ID?: string;
};

const DEFAULT_DB_ID = "c7cab17b-418e-4f3a-af93-20940801a192";
const DEFAULT_DB_NAME = "gaston-pois";

export async function getD1Quota(
  env: D1QuotaEnv,
  now: Date = new Date(),
): Promise<D1QuotaResponse> {
  const token = env.CF_ANALYTICS_TOKEN?.trim();
  if (!token) {
    return {
      ok: false,
      error: "analytics_token_missing",
      message:
        "CF_ANALYTICS_TOKEN absent — ajoutez « Account Analytics: Read » sur CLOUDFLARE_RADAR_API_TOKEN, puis redéployez le Worker (sync secret).",
    };
  }

  const accountId = (
    env.CF_ACCOUNT_ID ||
    env.CLOUDFLARE_ACCOUNT_ID ||
    ""
  ).trim();
  if (!accountId) {
    return {
      ok: false,
      error: "account_id_missing",
      message:
        "CF_ACCOUNT_ID / CLOUDFLARE_ACCOUNT_ID absent sur le Worker — sync depuis le secret GitHub au déploiement.",
    };
  }

  if (
    memoryCache &&
    now.getTime() - memoryCache.at < D1_QUOTA_CACHE_TTL_MS
  ) {
    return { ...memoryCache.payload, cached: true };
  }

  const databaseId = (env.D1_DATABASE_ID || DEFAULT_DB_ID).trim();
  const end = utcDateString(now);
  const startDate = new Date(
    Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() - 6),
  );
  const start = utcDateString(startDate);
  const storageStart = new Date(now.getTime() - 2 * 24 * 60 * 60 * 1000);

  try {
    const { daily, storage } = await fetchGraphQl(token, {
      accountTag: accountId,
      start,
      end,
      storageStart: storageStart.toISOString(),
      now: now.toISOString(),
    });
    const payload = buildOk(daily, storage, {
      databaseId,
      databaseName: DEFAULT_DB_NAME,
      now,
      cached: false,
    });
    memoryCache = { at: now.getTime(), payload };
    return payload;
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    if (memoryCache) {
      return {
        ...memoryCache.payload,
        cached: true,
      };
    }
    return {
      ok: false,
      error: "analytics_fetch_failed",
      message: `Échec GraphQL Analytics: ${msg.slice(0, 200)}`,
      fetched_at: now.toISOString(),
    };
  }
}
