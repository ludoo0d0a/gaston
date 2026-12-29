package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RoadNetworkClass

/**
 * [RoadGeometrySource] backed by Worker geohash tiles (R2 + Cache + Room).
 * Prefer this over `/v1/radar-roads` when tiles are published.
 */
class TileRoadGeometrySource(
    private val tileRepository: RadarTileRepository,
) : RoadGeometrySource {

    override suspend fun fetchRoadsNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): List<RoadPolyline> {
        val bundle = tileRepository.fetchAround(latitude, longitude, radiusKm)
        throwIfApiErrorWithEmptyApproaches(bundle)
        return with(BackendRoadGeometrySource) {
            bundle.approaches.mapNotNull { it.toRoadPolyline() }
        }
    }

    override suspend fun fetchRoadsAround(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        roadClass: RoadNetworkClass,
    ): List<RoadPolyline> {
        val radiusKm = (radiusMeters + 150.0) / 1000.0
        val bundle = tileRepository.fetchAround(latitude, longitude, radiusKm)
        // Keep every approach in range — [DangerZoneRepository] matches by radar id / tip.
        // Filtering by [roadClass] dropped valid corridors when OSM class ≠ VMA heuristic.
        throwIfApiErrorWithEmptyApproaches(bundle)
        return with(BackendRoadGeometrySource) {
            bundle.approaches.mapNotNull { it.toRoadPolyline() }
        }
    }

    override suspend fun clearCache() {
        tileRepository.clearCache()
    }

    /**
     * Empty approaches with an API error must not look like a successful "no corridor"
     * miss — otherwise [DangerZoneRepository] marks the zone as attempted forever.
     * Legitimate empty coverage leaves [RadarTileDataStatus.lastError] null.
     */
    private fun throwIfApiErrorWithEmptyApproaches(bundle: RadarTileRepository.Bundle) {
        if (bundle.approaches.isNotEmpty()) return
        val status = tileRepository.status.value
        val err = status.lastError ?: return
        val kind = status.lastFailureKind
            ?: RoadGeometryUnavailableException.inferKind(err)
        throw RoadGeometryUnavailableException(kind, err)
    }
}
