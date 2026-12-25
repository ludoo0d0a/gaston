const BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz";

export function encodeGeohash(
  lat: number,
  lon: number,
  precision = 5,
): string {
  let minLat = -90;
  let maxLat = 90;
  let minLon = -180;
  let maxLon = 180;
  let hash = "";
  let bit = 0;
  let ch = 0;
  let even = true;

  while (hash.length < precision) {
    if (even) {
      const mid = (minLon + maxLon) / 2;
      if (lon >= mid) {
        ch = (ch << 1) + 1;
        minLon = mid;
      } else {
        ch <<= 1;
        maxLon = mid;
      }
    } else {
      const mid = (minLat + maxLat) / 2;
      if (lat >= mid) {
        ch = (ch << 1) + 1;
        minLat = mid;
      } else {
        ch <<= 1;
        maxLat = mid;
      }
    }
    even = !even;
    bit += 1;
    if (bit === 5) {
      hash += BASE32[ch]!;
      bit = 0;
      ch = 0;
    }
  }
  return hash;
}

export function cellsForBbox(
  minLat: number,
  maxLat: number,
  minLon: number,
  maxLon: number,
  precision = 5,
): string[] {
  const cells = new Set<string>();
  const step = 0.02;
  for (let lat = minLat; lat <= maxLat + 1e-9; lat += step) {
    for (let lon = minLon; lon <= maxLon + 1e-9; lon += step) {
      cells.add(encodeGeohash(lat, lon, precision));
    }
  }
  cells.add(encodeGeohash(minLat, minLon, precision));
  cells.add(encodeGeohash(minLat, maxLon, precision));
  cells.add(encodeGeohash(maxLat, minLon, precision));
  cells.add(encodeGeohash(maxLat, maxLon, precision));
  cells.add(
    encodeGeohash((minLat + maxLat) / 2, (minLon + maxLon) / 2, precision),
  );
  return [...cells];
}
