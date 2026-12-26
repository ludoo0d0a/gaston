-- Tiny key/value meta (dataset version for Cache API / ETag invalidation).
-- One-row reads are rare: Worker keeps an in-memory TTL cache.
CREATE TABLE IF NOT EXISTS app_meta (
  key TEXT PRIMARY KEY NOT NULL,
  value TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

INSERT OR IGNORE INTO app_meta (key, value, updated_at)
VALUES ('radar_dataset_version', '1', datetime('now'));
