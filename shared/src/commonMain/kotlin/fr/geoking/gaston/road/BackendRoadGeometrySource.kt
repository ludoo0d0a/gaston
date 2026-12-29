package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RoadNetworkClass
import fr.geoking.gaston.api.radars.GastonRadarRoadsApiClient
import fr.geoking.gaston.api.radars.RadarRoadsApproach
import kotlin.math.absoluteValue

/**
 * [RoadGeometrySource] backed by Gaston Worker `/v1/radar-roads`
 * (precomputed OSM / Overture upstream approaches).
 *
 * When R2 geohash tiles are published, the Worker assembles this from tiles
 * (0 D1). App Room caches should key by **tile cell + dataset_version**
 * (`meta.dataset_version` / `x-gaston-dataset-version`) — see docs/radar-tiles.md.
 */
class BackendRoadGeometrySource(
    private val apiClient: GastonRadarRoadsApiClient,
    private val preferredProvider: String? = null,
) : RoadGeometrySource {

    override suspend fun fetchRoadsNear(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
    ): List<RoadPolyline> {
        if (apiClient.isMalformedKey) {
            throw RoadGeometryUnavailableException(
                RoadGeometryFailureKind.MalformedKey,
                "api_key_malformed",
            )
        }
        if (!apiClient.isConfigured) {
            throw RoadGeometryUnavailableException(
                RoadGeometryFailureKind.Unconfigured,
                "radar_roads_api_unconfigured",
            )
        }
        val response = apiClient.fetchRadarRoads(
            latitude = latitude,
            longitude = longitude,
            radiusKm = radiusKm,
            provider = preferredProvider,
        )
        return response.approaches.mapNotNull { it.toRoadPolyline() }
    }

    override suspend fun fetchRoadsAround(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        roadClass: RoadNetworkClass,
    ): List<RoadPolyline> {
        if (apiClient.isMalformedKey) {
            throw RoadGeometryUnavailableException(
                RoadGeometryFailureKind.MalformedKey,
                "api_key_malformed",
            )
        }
        if (!apiClient.isConfigured) {
            throw RoadGeometryUnavailableException(
                RoadGeometryFailureKind.Unconfigured,
                "radar_roads_api_unconfigured",
            )
        }
        val radiusKm = (radiusMeters + 150.0) / 1000.0
        val response = apiClient.fetchRadarRoads(
            latitude = latitude,
            longitude = longitude,
            radiusKm = radiusKm,
            provider = preferredProvider,
        )
        // Do not filter by [roadClass]: approach geometry is authoritative; zone VMA class
        // is only a label and often disagrees with OSM highway tags.
        return response.approaches.mapNotNull { it.toRoadPolyline() }
    }

    override suspend fun clearCache() {
        // Stateless HTTP source.
    }

    companion object {
        fun RadarRoadsApproach.toRoadPolyline(): RoadPolyline? {
            if (coordinates.size < 2) return null
            val points = coordinates.mapNotNull { c ->
                if (c.size < 2) return@mapNotNull null
                val lon = c[0]
                val lat = c[1]
                lat to lon
            }
            if (points.size < 2) return null
            return RoadPolyline(
                id = stableLongId(id),
                highwayType = roadClass,
                name = name ?: ref,
                points = points,
                maxspeed = maxspeed,
                oneway = when (oneway) {
                    1, -1 -> true
                    0 -> false
                    else -> null
                },
                direction = direction,
                provider = provider,
                ref = ref,
                radarId = radarId,
                approachBearingDeg = approachBearingDeg,
            )
        }

        /** Stable positive Long for Room / MapLibre ids from opaque approach ids. */
        fun stableLongId(raw: String): Long {
            var h = 1125899906842597L
            for (ch in raw) {
                h = (h * 131) + ch.code
            }
            return h.absoluteValue
        }
    }
}
