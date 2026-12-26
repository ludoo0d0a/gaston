-- Manual radar overrides (direction / bidirectional / disabled).
-- Survives zone re-imports; applied at read time over source props.
CREATE TABLE IF NOT EXISTS radar_overrides (
  radar_id TEXT PRIMARY KEY,
  bidirectional INTEGER,
  direction TEXT,
  disabled INTEGER NOT NULL DEFAULT 0,
  author TEXT NOT NULL,
  note TEXT,
  updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_radar_overrides_disabled ON radar_overrides(disabled);

-- Owner: Audun D16 curve enforces both directions (data.gouv has no bidirectional flag).
INSERT INTO radar_overrides (radar_id, bidirectional, direction, disabled, author, note, updated_at)
VALUES (
  'fr_radar_51514',
  1,
  NULL,
  0,
  'ludovic.valente@gmail.com',
  'D16 courbe Audun — double sens (owner)',
  '2026-12-26T02:45:00.000Z'
)
ON CONFLICT(radar_id) DO UPDATE SET
  bidirectional = excluded.bidirectional,
  direction = excluded.direction,
  disabled = excluded.disabled,
  author = excluded.author,
  note = excluded.note,
  updated_at = excluded.updated_at;
