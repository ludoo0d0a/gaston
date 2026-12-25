package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RoadNetworkClass

/**
 * Tries [primary] (e.g. Gaston backend) first; falls back to [fallback] (Overpass/Room)
 * when the primary returns empty or throws (except cancellation).
 */
class CompositeRoadGeometrySource(
    private val primary: RoadGeometrySource?,
    private val fallback: RoadGeometrySource,
) : RoadGeometrySource {

    override suspend fun fetchRoadsNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): List<RoadPolyline> {
        val fromPrimary = tryPrimary {
            primary?.fetchRoadsNear(latitude, longitude, radiusKm)
        }
        if (!fromPrimary.isNullOrEmpty()) return fromPrimary
        return fallback.fetchRoadsNear(latitude, longitude, radiusKm)
    }

    override suspend fun fetchRoadsAround(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        roadClass: RoadNetworkClass,
    ): List<RoadPolyline> {
        val fromPrimary = tryPrimary {
            primary?.fetchRoadsAround(latitude, longitude, radiusMeters, roadClass)
        }
        if (!fromPrimary.isNullOrEmpty()) return fromPrimary
        return fallback.fetchRoadsAround(latitude, longitude, radiusMeters, roadClass)
    }

    override suspend fun clearCache() {
        primary?.clearCache()
        fallback.clearCache()
    }

    private suspend fun tryPrimary(block: suspend () -> List<RoadPolyline>?): List<RoadPolyline>? {
        return try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
