/**
 * Manual radar overrides (D1 table radar_overrides).
 * Survives zone re-imports; applied when serving the public map and admin API.
 * Dataset-version bump is done by the Worker route after write (keeps this
 * module free of relative imports for node:test).
 */

export type RadarOverride = {
  radar_id: string;
  bidirectional: boolean | null;
  direction: string | null;
  disabled: boolean;
  author: string | null;
  note: string | null;
  updated_at: string | null;
};

type OverrideRow = {
  radar_id: string;
  bidirectional: number | null;
  direction: string | null;
  disabled: number | null;
  author: string | null;
  note: string | null;
  updated_at: string | null;
};

export function normalizeOverrideRow(row: OverrideRow | null | undefined): RadarOverride | null {
  if (!row?.radar_id) return null;
  const bidirectional =
    row.bidirectional === null || row.bidirectional === undefined
      ? null
      : Number(row.bidirectional) === 1;
  return {
    radar_id: String(row.radar_id),
    bidirectional,
    direction:
      row.direction == null || String(row.direction).trim() === ""
        ? null
        : String(row.direction).trim(),
    disabled: Number(row.disabled) === 1,
    author: row.author ? String(row.author) : null,
    note: row.note != null ? String(row.note) : null,
    updated_at: row.updated_at ? String(row.updated_at) : null,
  };
}

export function manuelProvenance(
  override: RadarOverride,
  now = new Date().toISOString(),
): Record<string, unknown> {
  return {
    provider: "manuel",
    external_id: override.radar_id,
    author: override.author,
    note: override.note,
    bidirectional: override.bidirectional,
    direction: override.direction,
    disabled: override.disabled,
    imported_at: override.updated_at || now,
  };
}

export async function loadOverridesMap(
  env: Env,
): Promise<Map<string, RadarOverride>> {
  const map = new Map<string, RadarOverride>();
  try {
    const result = await env.DB.prepare(
      `SELECT radar_id, bidirectional, direction, disabled, author, note, updated_at
       FROM radar_overrides`,
    ).all<OverrideRow>();
    for (const row of result.results ?? []) {
      const o = normalizeOverrideRow(row);
      if (o) map.set(o.radar_id, o);
    }
  } catch {
    /* table may be missing before migration */
  }
  return map;
}

/** Load overrides only for candidate radar ids (avoids a full-table scan on every map hit). */
export async function loadOverridesForRadarIds(
  env: Env,
  radarIds: string[],
): Promise<Map<string, RadarOverride>> {
  const map = new Map<string, RadarOverride>();
  if (!radarIds.length) return map;
  const chunkSize = 80;
  try {
    for (let i = 0; i < radarIds.length; i += chunkSize) {
      const chunk = radarIds.slice(i, i + chunkSize);
      const placeholders = chunk.map(() => "?").join(", ");
      const result = await env.DB.prepare(
        `SELECT radar_id, bidirectional, direction, disabled, author, note, updated_at
         FROM radar_overrides WHERE radar_id IN (${placeholders})`,
      )
        .bind(...chunk)
        .all<OverrideRow>();
      for (const row of result.results ?? []) {
        const o = normalizeOverrideRow(row);
        if (o) map.set(o.radar_id, o);
      }
    }
  } catch {
    /* table may be missing before migration */
  }
  return map;
}

export async function getOverride(
  env: Env,
  radarId: string,
): Promise<RadarOverride | null> {
  try {
    const row = await env.DB.prepare(
      `SELECT radar_id, bidirectional, direction, disabled, author, note, updated_at
       FROM radar_overrides WHERE radar_id = ?`,
    )
      .bind(radarId)
      .first<OverrideRow>();
    return normalizeOverrideRow(row ?? undefined);
  } catch {
    return null;
  }
}

export type OverrideWrite = {
  radar_id: string;
  bidirectional?: boolean | null;
  direction?: string | null;
  disabled?: boolean;
  author: string;
  note?: string | null;
};

export async function upsertOverride(
  env: Env,
  input: OverrideWrite,
): Promise<RadarOverride> {
  const radarId = String(input.radar_id || "").trim();
  if (!radarId) throw new Error("radar_id required");
  const author = String(input.author || "").trim();
  if (!author) throw new Error("author required");
  const now = new Date().toISOString();
  const existing = await getOverride(env, radarId);

  const bidirectional =
    input.bidirectional === undefined
      ? existing?.bidirectional ?? null
      : input.bidirectional;
  const direction =
    input.direction === undefined
      ? existing?.direction ?? null
      : input.direction == null || String(input.direction).trim() === ""
        ? null
        : String(input.direction).trim();
  const disabled =
    input.disabled === undefined
      ? existing?.disabled === true
      : input.disabled === true;
  const note =
    input.note === undefined ? existing?.note ?? null : input.note;

  const bidNum =
    bidirectional === null || bidirectional === undefined
      ? null
      : bidirectional
        ? 1
        : 0;

  await env.DB.prepare(
    `INSERT INTO radar_overrides (radar_id, bidirectional, direction, disabled, author, note, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?)
     ON CONFLICT(radar_id) DO UPDATE SET
       bidirectional = excluded.bidirectional,
       direction = excluded.direction,
       disabled = excluded.disabled,
       author = excluded.author,
       note = excluded.note,
       updated_at = excluded.updated_at`,
  )
    .bind(
      radarId,
      bidNum,
      direction,
      disabled ? 1 : 0,
      author,
      note,
      now,
    )
    .run();

  return {
    radar_id: radarId,
    bidirectional:
      bidirectional === null || bidirectional === undefined
        ? null
        : Boolean(bidirectional),
    direction,
    disabled,
    author,
    note: note != null ? String(note) : null,
    updated_at: now,
  };
}

export async function deleteOverride(env: Env, radarId: string): Promise<boolean> {
  const result = await env.DB.prepare(
    `DELETE FROM radar_overrides WHERE radar_id = ?`,
  )
    .bind(radarId)
    .run();
  return (result.meta?.changes ?? 0) > 0;
}

/** Merge override into zone props / bidirectional flags for the public map. */
export function applyOverrideToRadarFields(args: {
  id: string;
  bidirectional: boolean;
  props: Record<string, unknown>;
  provenance: unknown[];
  override: RadarOverride | null | undefined;
}): {
  drop: boolean;
  bidirectional: boolean;
  props: Record<string, unknown>;
  provenance: unknown[];
  override: RadarOverride | null;
} {
  const { id, override } = args;
  if (!override) {
    return {
      drop: false,
      bidirectional: args.bidirectional,
      props: args.props,
      provenance: args.provenance,
      override: null,
    };
  }
  if (override.disabled) {
    return {
      drop: true,
      bidirectional: args.bidirectional,
      props: args.props,
      provenance: args.provenance,
      override,
    };
  }

  let bidirectional = args.bidirectional;
  if (override.bidirectional !== null && override.bidirectional !== undefined) {
    bidirectional = override.bidirectional;
  }
  const props: Record<string, unknown> = { ...args.props };
  if (override.bidirectional !== null && override.bidirectional !== undefined) {
    props.bidirectional = override.bidirectional;
  }
  if (override.direction != null) {
    props.direction = override.direction;
  }
  props.manual_override = {
    bidirectional: override.bidirectional,
    direction: override.direction,
    author: override.author,
    note: override.note,
    updated_at: override.updated_at,
  };
  const withoutManuel = (args.provenance || []).filter(
    (p) => !(p && typeof p === "object" && (p as { provider?: string }).provider === "manuel"),
  );
  const provenance = [...withoutManuel, manuelProvenance(override)];
  return {
    drop: false,
    bidirectional,
    props,
    provenance,
    override,
  };
}
