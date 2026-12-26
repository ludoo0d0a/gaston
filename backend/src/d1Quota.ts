/**
 * Cloudflare Free quotas (D1 + R2) via GraphQL Analytics API.
 * Cached ~5 min so admin page refreshes do not burn analytics calls.
 *
 * Does **not** touch D1 — safe while Free row quota is exhausted.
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

/** R2 Free monthly allowances (account). */
export const R2_FREE_LIMITS = {
  classAMonth: 1_000_000,
  classBMonth: 10_000_000,
  storageBytes: 10 * 1024 * 1024 * 1024,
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

export type R2QuotaBlock = {
  class_a: number;
  class_b: number;
  class_a_pct: number;
  class_b_pct: number;
  storage_bytes: number;
  storage_pct: number;
  state: QuotaState;
  period_start: string;
  period_end: string;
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
    r2_class_a_month: number;
    r2_class_b_month: number;
    r2_storage_bytes: number;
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
  r2: R2QuotaBlock;
  history: D1DayUsage[];
  warnings?: string[];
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

/** R2 Class A (mutate) vs Class B (read) — Cloudflare actionType dimension. */
const R2_CLASS_A = new Set([
  "ListBuckets",
  "PutBucket",
  "ListObjects",
  "PutObject",
  "CopyObject",
  "CompleteMultipartUpload",
  "CreateMultipartUpload",
  "LifecycleStorageTierTransition",
  "ListMultipartUploads",
  "UploadPart",
  "UploadPartCopy",
  "ListParts",
  "PutBucketEncryption",
  "PutBucketCors",
  "PutBucketLifecycleConfiguration",
]);

const R2_CLASS_B = new Set([
  "HeadBucket",
  "HeadObject",
  "GetObject",
  "UsageSummary",
  "GetBucketEncryption",
  "GetBucketLocation",
  "GetBucketCors",
  "GetBucketLifecycleConfiguration",
]);

export function classifyR2Action(actionType: string): "A" | "B" | "free" {
  if (R2_CLASS_A.has(actionType)) return "A";
  if (R2_CLASS_B.has(actionType)) return "B";
  // DeleteObject / AbortMultipartUpload / unknown → free or ignore
  return "free";
}

export function sumR2Ops(
  rows: Array<{ sum?: { requests?: number }; dimensions?: { actionType?: string } }>,
): { classA: number; classB: number } {
  let classA = 0;
  let classB = 0;
  for (const row of rows) {
    const n = Number(row.sum?.requests ?? 0);
    const kind = classifyR2Action(String(row.dimensions?.actionType || ""));
    if (kind === "A") classA += n;
    else if (kind === "B") classB += n;
  }
  return { classA, classB };
}

type GqlDay = {
  sum?: { rowsRead?: number; rowsWritten?: number };
  dimensions?: { date?: string };
};

type GqlStorage = {
  max?: { databaseSizeBytes?: number };
  dimensions?: { databaseId?: string; datetime?: string };
};

type GqlR2Op = {
  sum?: { requests?: number };
  dimensions?: { actionType?: string };
};

type GqlR2Storage = {
  max?: { payloadSize?: number; metadataSize?: number };
  dimensions?: { datetime?: string; bucketName?: string };
};

async function graphqlRequest(
  token: string,
  query: string,
  variables: Record<string, string>,
): Promise<{
  data?: Record<string, unknown>;
  errors?: Array<{ message?: string }>;
}> {
  const res = await fetch("https://api.cloudflare.com/client/v4/graphql", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify({ query, variables }),
    signal: AbortSignal.timeout(10_000),
  });
  const text = await res.text();
  let body: {
    data?: Record<string, unknown>;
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
  return body;
}

function accountNode(data: Record<string, unknown> | undefined): Record<string, unknown> | null {
  const viewer = data?.viewer as
    | { accounts?: Array<Record<string, unknown>> }
    | undefined;
  return viewer?.accounts?.[0] ?? null;
}

const D1_DAILY_QUERY = `
query D1Daily($accountTag: string!, $start: Date!, $end: Date!) {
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
    }
  }
}
`;

const D1_STORAGE_QUERY = `
query D1Storage($accountTag: string!, $storageStart: Time!, $now: Time!) {
  viewer {
    accounts(filter: { accountTag: $accountTag }) {
      storage: d1StorageAdaptiveGroups(
        limit: 100
        filter: { datetime_geq: $storageStart, datetime_leq: $now }
        orderBy: [datetime_DESC]
      ) {
        max { databaseSizeBytes }
        dimensions { databaseId datetime }
      }
    }
  }
}
`;

const R2_OPS_QUERY = `
query R2Ops($accountTag: string!, $start: Time!, $end: Time!) {
  viewer {
    accounts(filter: { accountTag: $accountTag }) {
      ops: r2OperationsAdaptiveGroups(
        limit: 100
        filter: { datetime_geq: $start, datetime_leq: $end }
      ) {
        sum { requests }
        dimensions { actionType }
      }
    }
  }
}
`;

const R2_STORAGE_QUERY = `
query R2Storage($accountTag: string!, $start: Time!, $end: Time!) {
  viewer {
    accounts(filter: { accountTag: $accountTag }) {
      storage: r2StorageAdaptiveGroups(
        limit: 100
        filter: { datetime_geq: $start, datetime_leq: $end }
        orderBy: [datetime_DESC]
      ) {
        max { payloadSize metadataSize }
        dimensions { datetime bucketName }
      }
    }
  }
}
`;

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
  r2: { classA: number; classB: number; storageBytes: number; periodStart: string; periodEnd: string },
  opts: {
    databaseId: string;
    databaseName: string;
    now: Date;
    cached: boolean;
    warnings: string[];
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

  const class_a_pct = pctOf(r2.classA, R2_FREE_LIMITS.classAMonth);
  const class_b_pct = pctOf(r2.classB, R2_FREE_LIMITS.classBMonth);
  const storage_pct = pctOf(r2.storageBytes, R2_FREE_LIMITS.storageBytes);
  const r2State = worstState(
    quotaState(class_a_pct),
    quotaState(class_b_pct),
    quotaState(storage_pct),
  );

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
      r2_class_a_month: R2_FREE_LIMITS.classAMonth,
      r2_class_b_month: R2_FREE_LIMITS.classBMonth,
      r2_storage_bytes: R2_FREE_LIMITS.storageBytes,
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
    r2: {
      class_a: r2.classA,
      class_b: r2.classB,
      class_a_pct,
      class_b_pct,
      storage_bytes: r2.storageBytes,
      storage_pct,
      state: r2State,
      period_start: r2.periodStart,
      period_end: r2.periodEnd,
    },
    history,
    ...(opts.warnings.length ? { warnings: opts.warnings } : {}),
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
  const monthStart = new Date(
    Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), 1, 0, 0, 0),
  );
  const warnings: string[] = [];

  // Split queries so a single dataset/field error does not blank the whole panel.
  let daily: GqlDay[] = [];
  try {
    const body = await graphqlRequest(token, D1_DAILY_QUERY, {
      accountTag: accountId,
      start,
      end,
    });
    const acct = accountNode(body.data);
    daily = (acct?.daily as GqlDay[]) ?? [];
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    if (memoryCache) {
      return { ...memoryCache.payload, cached: true };
    }
    return {
      ok: false,
      error: "analytics_fetch_failed",
      message: `Échec GraphQL D1 (lectures/écritures): ${msg.slice(0, 200)}`,
      fetched_at: now.toISOString(),
    };
  }

  let storage: GqlStorage[] = [];
  try {
    const body = await graphqlRequest(token, D1_STORAGE_QUERY, {
      accountTag: accountId,
      storageStart: storageStart.toISOString(),
      now: now.toISOString(),
    });
    const acct = accountNode(body.data);
    storage = (acct?.storage as GqlStorage[]) ?? [];
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    warnings.push(`D1 stockage: ${msg.slice(0, 120)}`);
  }

  let classA = 0;
  let classB = 0;
  try {
    const body = await graphqlRequest(token, R2_OPS_QUERY, {
      accountTag: accountId,
      start: monthStart.toISOString(),
      end: now.toISOString(),
    });
    const acct = accountNode(body.data);
    const ops = (acct?.ops as GqlR2Op[]) ?? [];
    const summed = sumR2Ops(ops);
    classA = summed.classA;
    classB = summed.classB;
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    warnings.push(`R2 opérations: ${msg.slice(0, 120)}`);
  }

  let r2StorageBytes = 0;
  try {
    const body = await graphqlRequest(token, R2_STORAGE_QUERY, {
      accountTag: accountId,
      start: new Date(now.getTime() - 2 * 24 * 60 * 60 * 1000).toISOString(),
      end: now.toISOString(),
    });
    const acct = accountNode(body.data);
    const rows = (acct?.storage as GqlR2Storage[]) ?? [];
    // Sum latest sample per bucket (rows are datetime_DESC).
    const seen = new Set<string>();
    for (const row of rows) {
      const key = String(row.dimensions?.bucketName || "_account");
      if (seen.has(key)) continue;
      seen.add(key);
      r2StorageBytes +=
        Number(row.max?.payloadSize ?? 0) + Number(row.max?.metadataSize ?? 0);
    }
  } catch (err) {
    const msg = err instanceof Error ? err.message : String(err);
    warnings.push(`R2 stockage: ${msg.slice(0, 120)}`);
  }

  const payload = buildOk(
    daily,
    storage,
    {
      classA,
      classB,
      storageBytes: r2StorageBytes,
      periodStart: monthStart.toISOString(),
      periodEnd: now.toISOString(),
    },
    {
      databaseId,
      databaseName: DEFAULT_DB_NAME,
      now,
      cached: false,
      warnings,
    },
  );
  memoryCache = { at: now.getTime(), payload };
  return payload;
}
