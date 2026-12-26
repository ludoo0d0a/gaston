/**
 * Manual radar overrides — separate from zone props so re-imports never wipe them.
 * Fields: bidirectional (bool|null), direction (string|null), disabled (bool).
 * Null field = leave source value unchanged.
 */

export function normalizeOverrideRow(row) {
  if (!row || !row.radar_id) return null;
  const bidirectional =
    row.bidirectional === null || row.bidirectional === undefined
      ? null
      : Number(row.bidirectional) === 1 || row.bidirectional === true;
  const disabled =
    Number(row.disabled) === 1 || row.disabled === true || row.disabled === "true";
  const direction =
    row.direction == null || String(row.direction).trim() === ""
      ? null
      : String(row.direction).trim();
  return {
    radar_id: String(row.radar_id),
    bidirectional,
    direction,
    disabled,
    author: row.author ? String(row.author) : null,
    note: row.note != null ? String(row.note) : null,
    updated_at: row.updated_at ? String(row.updated_at) : null,
  };
}

/** Provenance entry shown as "manuel" in the map popup. */
export function manuelProvenance(override, { now = new Date().toISOString() } = {}) {
  if (!override) return null;
  return {
    provider: "manuel",
    external_id: override.radar_id,
    author: override.author || null,
    note: override.note || null,
    bidirectional: override.bidirectional,
    direction: override.direction,
    disabled: override.disabled === true,
    imported_at: override.updated_at || now,
  };
}

/**
 * Apply one override onto a radar / zone-shaped object.
 * @returns {object|null} null when disabled (caller should drop it).
 */
export function applyRadarOverride(radar, override) {
  if (!radar) return null;
  if (!override) return radar;
  if (override.disabled) return null;

  const next = { ...radar };
  if (override.bidirectional !== null && override.bidirectional !== undefined) {
    next.bidirectional = override.bidirectional === true;
  }
  if (override.direction != null) {
    next.direction = override.direction;
  }

  const props = { ...(radar.props || {}) };
  if (override.bidirectional !== null && override.bidirectional !== undefined) {
    props.bidirectional = override.bidirectional === true;
  }
  if (override.direction != null) {
    props.direction = override.direction;
  }
  const manuel = manuelProvenance(override);
  const prevProv = Array.isArray(props.provenance) ? props.provenance : [];
  const withoutManuel = prevProv.filter((p) => p?.provider !== "manuel");
  props.provenance = manuel ? [...withoutManuel, manuel] : withoutManuel;
  props.manual_override = {
    bidirectional: override.bidirectional,
    direction: override.direction,
    author: override.author,
    note: override.note,
    updated_at: override.updated_at,
  };
  next.props = props;
  next.override = override;
  return next;
}

/**
 * Apply a map of radar_id → override. Disabled radars are omitted.
 * @param {object[]} radars
 * @param {Map<string, object>|object[]} overrides
 */
export function applyRadarOverrides(radars, overrides) {
  const byId =
    overrides instanceof Map
      ? overrides
      : new Map(
          (overrides || [])
            .map((o) => normalizeOverrideRow(o))
            .filter(Boolean)
            .map((o) => [o.radar_id, o]),
        );
  const out = [];
  for (const radar of radars || []) {
    const applied = applyRadarOverride(radar, byId.get(radar.id) || null);
    if (applied) out.push(applied);
  }
  return out;
}

export function overridesById(rows) {
  const map = new Map();
  for (const raw of rows || []) {
    const o = normalizeOverrideRow(raw);
    if (o) map.set(o.radar_id, o);
  }
  return map;
}
