-- Optional inbound bearing (degrees, 0=north) for each approach polyline.
ALTER TABLE radar_approaches ADD COLUMN approach_bearing_deg REAL;
