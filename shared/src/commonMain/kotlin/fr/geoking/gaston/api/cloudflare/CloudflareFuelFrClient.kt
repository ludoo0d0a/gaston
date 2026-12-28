package fr.geoking.gaston.api.cloudflare

import fr.geoking.gaston.geo.Geohash
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Client for Gaston Worker French fuel R2 tiles:
 * - [GET /v1/stations/fuel-fr/manifest]
 * - [GET /v1/stations/fuel-fr/{geohash}]
 *
 * Authenticated with mobile [apiKey] ([APP_API_KEY] / [GASTON_API_KEY]). Supports ETag / 304.
 */
class CloudflareFuelFrClient(
    private val client: HttpClient,
    private val baseUrl: String,
    private val apiKey: String,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    suspend fun fetchManifest(ifNoneMatch: String? = null): FuelFrManifestFetch {
        if (!isConfigured) return FuelFrManifestFetch.Unavailable
        val url = baseUrl.trimEnd('/') + "/v1/stations/fuel-fr/manifest"
        return runCatching {
            val response = client.get(url) {
                header("Authorization", "Bearer $apiKey")
                if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
            }
            val etag = response.headers["etag"]
            val version = response.headers["x-gaston-dataset-version"]
            when (response.status) {
                HttpStatusCode.NotModified -> FuelFrManifestFetch.NotModified(etag = etag, version = version)
                HttpStatusCode.OK -> {
                    val body = json.decodeFromString(FuelFrManifestDto.serializer(), response.bodyAsText())
                    FuelFrManifestFetch.Ok(body, etag = etag)
                }
                else -> FuelFrManifestFetch.Error(
                    status = response.status.value,
                    message = response.bodyAsText().take(200),
                )
            }
        }.getOrElse { e ->
            FuelFrManifestFetch.Error(status = null, message = e.message ?: "network_error")
        }
    }

    suspend fun fetchTile(cell: String, ifNoneMatch: String? = null): FuelFrTileFetch {
        if (!isConfigured) return FuelFrTileFetch.Unavailable
        val url = baseUrl.trimEnd('/') + "/v1/stations/fuel-fr/" + cell
        return runCatching {
            val response = client.get(url) {
                header("Authorization", "Bearer $apiKey")
                if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
            }
            val etag = response.headers["etag"]
            val version = response.headers["x-gaston-dataset-version"]
            when (response.status) {
                HttpStatusCode.NotModified -> FuelFrTileFetch.NotModified(etag = etag, version = version)
                HttpStatusCode.OK -> {
                    val text = response.bodyAsText()
                    val body = json.decodeFromString(FuelFrTileDto.serializer(), text)
                    FuelFrTileFetch.Ok(
                        tile = body.copy(cell = body.cell.ifBlank { cell }),
                        etag = etag,
                        version = version ?: body.datasetVersion,
                    )
                }
                HttpStatusCode.NotFound -> FuelFrTileFetch.Missing(cell)
                else -> FuelFrTileFetch.Error(
                    status = response.status.value,
                    message = response.bodyAsText().take(200),
                )
            }
        }.getOrElse { e ->
            FuelFrTileFetch.Error(status = null, message = e.message ?: "network_error")
        }
    }

    companion object {
        /** Must match backend `FUEL_FR_PRECISION` (geohash-4 tiles). */
        const val FUEL_FR_PRECISION: Int = 4

        fun cellsForViewport(
            latitude: Double,
            longitude: Double,
            radiusKm: Double,
        ): List<String> = Geohash.cellsAround(
            latitude = latitude,
            longitude = longitude,
            radiusKm = radiusKm,
            precision = FUEL_FR_PRECISION,
        ).take(40)
    }
}

sealed class FuelFrManifestFetch {
    data class Ok(val manifest: FuelFrManifestDto, val etag: String?) : FuelFrManifestFetch()
    data class NotModified(val etag: String?, val version: String?) : FuelFrManifestFetch()
    data class Error(val status: Int?, val message: String) : FuelFrManifestFetch()
    data object Unavailable : FuelFrManifestFetch()
}

sealed class FuelFrTileFetch {
    data class Ok(
        val tile: FuelFrTileDto,
        val etag: String?,
        val version: String?,
    ) : FuelFrTileFetch()

    data class NotModified(val etag: String?, val version: String?) : FuelFrTileFetch()
    data class Missing(val cell: String) : FuelFrTileFetch()
    data class Error(val status: Int?, val message: String) : FuelFrTileFetch()
    data object Unavailable : FuelFrTileFetch()
}

@Serializable
data class FuelFrManifestDto(
    val scheme: String = "geohash",
    val dataset: String = "fuel-fr",
    val version: String = "",
    val generatedAt: String? = null,
    val precision: Int = 4,
    val stationCount: Int = 0,
    val brandedCount: Int = 0,
    val brandCoveragePct: Double = 0.0,
    val tileCount: Int = 0,
    val tiles: List<FuelFrManifestTileDto> = emptyList(),
)

@Serializable
data class FuelFrManifestTileDto(
    val cell: String,
    val precision: Int = 4,
    val hash: String? = null,
    val stationCount: Int = 0,
)

@Serializable
data class FuelFrTileDto(
    val cell: String = "",
    val precision: Int = 4,
    val datasetVersion: String? = null,
    val generatedAt: String? = null,
    val stations: List<FuelFrStationDto> = emptyList(),
)

@Serializable
data class FuelFrStationDto(
    val id: String,
    val name: String = "Station",
    val brand: String? = null,
    val brandSource: String? = null,
    val lat: Double,
    val lon: Double,
    val address: String = "",
    val isOnHighway: Boolean = false,
    val open24h: Boolean = false,
    val fuels: List<FuelFrFuelDto> = emptyList(),
    val services: List<String> = emptyList(),
    val source: String? = null,
)

@Serializable
data class FuelFrFuelDto(
    val name: String,
    val price: Double = 0.0,
    val updatedAt: String? = null,
    val outOfStock: Boolean = false,
    val shortageType: String? = null,
    val shortageStart: String? = null,
)
