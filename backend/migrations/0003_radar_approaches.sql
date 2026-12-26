-- Upstream road approaches to speed cameras (provider-agnostic).
-- Populated by GitHub Actions (OSM / Overture); served by GET /v1/radar-roads.
-- Volume target: ~7–15k rows, tens of MB — well under D1 Free (500 MB / 100k writes/day).

CREATE TABLE IF NOT EXISTS radar_approaches (
  id TEXT PRIMARY KEY,
  radar_id TEXT NOT NULL,
  provider TEXT NOT NULL,
  provider_feature_id TEXT NOT NULL,
  road_class TEXT,
  name TEXT,
  ref TEXT,
  maxspeed INTEGER,
  oneway INTEGER,
  direction TEXT NOT NULL DEFAULT 'toward_radar',
  distance_m REAL,
  geom_json TEXT NOT NULL,
  cell TEXT NOT NULL,
  radar_lat REAL NOT NULL,
  radar_lon REAL NOT NULL,
  dataset_version TEXT,
  attribution TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_radar_approaches_cell ON radar_approaches(cell);
CREATE INDEX IF NOT EXISTS idx_radar_approaches_radar ON radar_approaches(radar_id);
CREATE INDEX IF NOT EXISTS idx_radar_approaches_provider ON radar_approaches(provider);
CREATE INDEX IF NOT EXISTS idx_radar_approaches_radar_lat_lon ON radar_approaches(radar_lat, radar_lon);
