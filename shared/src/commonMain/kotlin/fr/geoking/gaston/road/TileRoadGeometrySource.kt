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
        return with(BackendRoadGeometrySource) {
            bundle.approaches
                .mapNotNull { it.toRoadPolyline() }
                .filter { RoadGeometryRepository.matchesRoadClass(it.highwayType, roadClass) }
        }
    }

    override suspend fun clearCache() {
        tileRepository.clearCache()
    }
}
