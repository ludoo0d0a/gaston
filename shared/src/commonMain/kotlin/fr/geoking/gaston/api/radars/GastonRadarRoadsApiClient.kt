package fr.geoking.gaston.api.radars

import fr.geoking.gaston.api.GastonApiCredentials
import fr.geoking.gaston.road.RoadGeometryFailureKind
import fr.geoking.gaston.road.RoadGeometryUnavailableException
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Client for Gaston Worker [GET /v1/radar-roads].
 * Requires [baseUrl] (e.g. https://gaston-api….workers.dev) and Bearer [apiKey].
 * [apiKey] is trimmed; malformed keys throw [RoadGeometryUnavailableException] without sending.
 * HTTP / network failures throw typed [RoadGeometryUnavailableException] (never silent null).
 */
class GastonRadarRoadsApiClient(
    private val client: HttpClient,
    baseUrl: String,
    apiKey: String,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val baseUrl: String = baseUrl.trim()
    private val rawKey: String = GastonApiCredentials.normalize(apiKey)
    private val resolvedKey: String? = GastonApiCredentials.resolve(apiKey)

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && !resolvedKey.isNullOrBlank()

    val isMalformedKey: Boolean
        get() = baseUrl.isNotBlank() && rawKey.isNotBlank() && resolvedKey == null

    /**
     * @return decoded payload on 2xx
     * @throws RoadGeometryUnavailableException on auth / network / server / client failures
     */
    suspend fun fetchRadarRoads(
        latitude: Double,
        longitude: Double,
        radiusKm: Double,
        provider: String? = null,
        limit: Int = 200,
    ): RadarRoadsResponse {
        if (baseUrl.isBlank() || rawKey.isBlank()) {
            throw RoadGeometryUnavailableException(
                RoadGeometryFailureKind.Unconfigured,
                "radar_roads_api_unconfigured",
            )
        }
        val key = resolvedKey ?: throw RoadGeometryUnavailableException(
            RoadGeometryFailureKind.MalformedKey,
            "api_key_malformed",
        )
        val url = baseUrl.trimEnd('/') + "/v1/radar-roads"
        return try {
            val response = client.get(url) {
                header("Authorization", "Bearer $key")
                parameter("lat", latitude)
                parameter("lon", longitude)
                parameter("radius_km", radiusKm)
                parameter("limit", limit)
                if (!provider.isNullOrBlank()) parameter("provider", provider)
            }
            val status = response.status.value
            if (status !in 200..299) {
                val body = runCatching { response.bodyAsText().take(200) }.getOrDefault("")
                val detail = GastonApiCredentials.sanitizeMessage(
                    "HTTP $status: $body".trimEnd(':', ' '),
                    key,
                )
                throw RoadGeometryUnavailableException(
                    RoadGeometryUnavailableException.fromHttpStatus(status, detail),
                    detail,
                )
            }
            json.decodeFromString(RadarRoadsResponse.serializer(), response.bodyAsText())
        } catch (e: RoadGeometryUnavailableException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = GastonApiCredentials.sanitizeMessage(e.message, key)
            throw RoadGeometryUnavailableException(
                RoadGeometryUnavailableException.fromHttpStatus(null, detail),
                detail,
                e,
            )
        }
    }
}

@Serializable
data class RadarRoadsResponse(
    val radars: List<RadarRoadsRadar> = emptyList(),
    val approaches: List<RadarRoadsApproach> = emptyList(),
    val meta: RadarRoadsMeta? = null,
)

@Serializable
data class RadarRoadsRadar(
    val id: String,
    val lat: Double,
    val lon: Double,
    @SerialName("distance_km") val distanceKm: Double = 0.0,
)

@Serializable
data class RadarRoadsApproach(
    val id: String,
    @SerialName("radar_id") val radarId: String,
    val provider: String,
    @SerialName("provider_feature_id") val providerFeatureId: String,
    @SerialName("road_class") val roadClass: String? = null,
    val name: String? = null,
    val ref: String? = null,
    val maxspeed: Int? = null,
    val oneway: Int? = null,
    val direction: String = "toward_radar",
    @SerialName("approach_bearing_deg") val approachBearingDeg: Double? = null,
    @SerialName("distance_m") val distanceM: Double? = null,
    /** GeoJSON order: [lon, lat]. */
    val coordinates: List<List<Double>> = emptyList(),
    @SerialName("dataset_version") val datasetVersion: String? = null,
    val attribution: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class RadarRoadsMeta(
    @SerialName("count_radars") val countRadars: Int = 0,
    @SerialName("count_approaches") val countApproaches: Int = 0,
    val attribution: List<String> = emptyList(),
    val note: String? = null,
    @SerialName("dataset_version") val datasetVersion: String? = null,
    val source: String? = null,
)
