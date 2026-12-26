package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RadarRoadCorridorPolygon
import fr.geoking.gaston.persistence.RadarCorridorDao
import fr.geoking.gaston.poi.Poi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Room cache for corridor polygons already produced from backend approaches.
 * Does **not** compute corridors locally (no Overpass / [fr.geoking.gaston.aac.RadarRoadCorridorCalculator]
 * walk). Miss → null until [DangerZoneRepository] enrichment writes via the tile pipeline.
 */
class RoomRadarCorridorRepository(
    private val corridorDao: RadarCorridorDao,
    private val cacheValidityMs: Long = DEFAULT_CACHE_VALIDITY_MS
) {
    companion object {
        const val DEFAULT_CACHE_VALIDITY_MS = 7 * 24 * 3600 * 1000L
    }

    private val mutex = Mutex()

    suspend fun getCorridorForRadar(
        poi: Poi,
        @Suppress("UNUSED_PARAMETER") roadPolylines: List<RoadPolyline>,
    ): RadarRoadCorridorPolygon? = mutex.withLock {
        val minUpdatedAtMs = System.currentTimeMillis() - cacheValidityMs
        val cached = runCatching { corridorDao.getCorridor(poi.id) }.getOrNull()
        if (cached == null || cached.updatedAtMs < minUpdatedAtMs) return null
        val points = parsePointsJson(cached.pointsJson)
        if (points.size < 4) return null
        return RadarRoadCorridorPolygon(
            poiId = cached.poiId,
            zoneRadiusMeters = cached.zoneRadiusMeters,
            fillArgb = cached.fillArgb,
            strokeArgb = cached.strokeArgb,
            points = points,
        )
    }

    private fun parsePointsJson(jsonStr: String): List<Pair<Double, Double>> {
        val result = mutableListOf<Pair<Double, Double>>()
        val regex = Regex("""\[\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\]""")
        regex.findAll(jsonStr).forEach { match ->
            val lat = match.groupValues[1].toDoubleOrNull()
            val lon = match.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null) {
                result.add(lat to lon)
            }
        }
        return result
    }
}
