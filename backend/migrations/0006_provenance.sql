-- Provenance of each approach (providers, external ids, import time).
ALTER TABLE radar_approaches ADD COLUMN provenance_json TEXT NOT NULL DEFAULT '[]';
