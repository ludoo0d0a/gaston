-- Geohash cell so the public radar map can query a viewport without a full zones scan.
ALTER TABLE zones ADD COLUMN cell TEXT;
CREATE INDEX IF NOT EXISTS idx_zones_cell ON zones(cell);
