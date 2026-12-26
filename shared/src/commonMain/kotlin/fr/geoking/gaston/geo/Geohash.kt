package fr.geoking.gaston.geo

/**
 * Geohash encode + bbox cell enumeration (precision 5 ≈ Worker radar tiles).
 * Aligned with `backend/src/geohash.ts`.
 */
object Geohash {
    private const val BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz"
    const val TILE_PRECISION = 5

    fun encode(lat: Double, lon: Double, precision: Int = TILE_PRECISION): String {
        var minLat = -90.0
        var maxLat = 90.0
        var minLon = -180.0
        var maxLon = 180.0
        val hash = StringBuilder()
        var bit = 0
        var ch = 0
        var even = true
        while (hash.length < precision) {
            if (even) {
                val mid = (minLon + maxLon) / 2.0
                if (lon >= mid) {
                    ch = (ch shl 1) + 1
                    minLon = mid
                } else {
                    ch = ch shl 1
                    maxLon = mid
                }
            } else {
                val mid = (minLat + maxLat) / 2.0
                if (lat >= mid) {
                    ch = (ch shl 1) + 1
                    minLat = mid
                } else {
                    ch = ch shl 1
                    maxLat = mid
                }
            }
            even = !even
            bit += 1
            if (bit == 5) {
                hash.append(BASE32[ch])
                bit = 0
                ch = 0
            }
        }
        return hash.toString()
    }

    fun cellsForBbox(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        precision: Int = TILE_PRECISION,
    ): List<String> {
        val cells = linkedSetOf<String>()
        val step = 0.02
        var lat = minLat
        while (lat <= maxLat + 1e-9) {
            var lon = minLon
            while (lon <= maxLon + 1e-9) {
                cells.add(encode(lat, lon, precision))
                lon += step
            }
            lat += step
        }
        cells.add(encode(minLat, minLon, precision))
        cells.add(encode(minLat, maxLon, precision))
        cells.add(encode(maxLat, minLon, precision))
        cells.add(encode(maxLat, maxLon, precision))
        cells.add(encode((minLat + maxLat) / 2.0, (minLon + maxLon) / 2.0, precision))
        return cells.toList()
    }

    fun cellsAround(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
        precision: Int = TILE_PRECISION,
        routeAhead: List<Pair<Double, Double>> = emptyList(),
    ): List<String> {
        val deltaLat = radiusKm / 111.0
        val cosLat = kotlin.math.cos(latitude * kotlin.math.PI / 180.0).coerceAtLeast(0.01)
        val deltaLon = radiusKm / (111.0 * cosLat)
        val cells = linkedSetOf<String>()
        cells.addAll(
            cellsForBbox(
                minLat = latitude - deltaLat,
                maxLat = latitude + deltaLat,
                minLon = longitude - deltaLon,
                maxLon = longitude + deltaLon,
                precision = precision,
            ),
        )
        for ((lat, lon) in routeAhead) {
            cells.add(encode(lat, lon, precision))
        }
        return cells.toList()
    }
}
