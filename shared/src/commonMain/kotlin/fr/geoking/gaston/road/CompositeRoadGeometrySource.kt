package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RoadNetworkClass

/**
 * Tries [primary] (e.g. Worker tiles) first; falls back to [fallback] (`/v1/radar-roads`)
 * when the primary returns empty or throws a **transient** failure.
 *
 * Permanent failures (unconfigured / malformed key / 401 / 403) are rethrown so the
 * typed cause reaches [fr.geoking.gaston.aac.DangerZoneRepository] and the corridor store.
 * Never falls through to Overpass — callers wire Worker sources only.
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
        } catch (e: RoadGeometryUnavailableException) {
            if (e.kind.isPermanent) throw e
            null
        } catch (_: Exception) {
            null
        }
    }
}
