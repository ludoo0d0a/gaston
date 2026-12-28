package fr.geoking.gaston.api.irve

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Client for Gaston Worker French IRVE tile endpoints:
 * - [GET /v1/stations/irve-fr/manifest]
 * - [GET /v1/stations/irve-fr/tiles/{geohash}]
 *
 * Authenticated with mobile [apiKey] (APP_API_KEY / GASTON_API_KEY). Supports ETag / 304.
 */
class GastonIrveFrTilesApiClient(
    private val client: HttpClient,
    private val baseUrl: String,
    private val apiKey: String,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    suspend fun fetchManifest(ifNoneMatch: String? = null): IrveFrManifestFetch {
        if (!isConfigured) return IrveFrManifestFetch.Unavailable
        val url = baseUrl.trimEnd('/') + "/v1/stations/irve-fr/manifest"
        return runCatching {
            val response = client.get(url) {
                header("Authorization", "Bearer $apiKey")
                if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
            }
            val etag = response.headers["etag"]
            val version = response.headers["x-gaston-dataset-version"]
            when (response.status) {
                HttpStatusCode.NotModified -> IrveFrManifestFetch.NotModified(etag = etag, version = version)
                HttpStatusCode.OK -> {
                    val body = json.decodeFromString(IrveFrTilesManifest.serializer(), response.bodyAsText())
                    IrveFrManifestFetch.Ok(body, etag = etag)
                }
                else -> IrveFrManifestFetch.Error(
                    status = response.status.value,
                    message = response.bodyAsText().take(200),
                )
            }
        }.getOrElse { e ->
            IrveFrManifestFetch.Error(status = null, message = e.message ?: "network_error")
        }
    }

    suspend fun fetchTile(
        cell: String,
        ifNoneMatch: String? = null,
    ): IrveFrTileCellFetch {
        if (!isConfigured) return IrveFrTileCellFetch.Unavailable
        val url = baseUrl.trimEnd('/') + "/v1/stations/irve-fr/tiles/" + cell
        return runCatching {
            val response = client.get(url) {
                header("Authorization", "Bearer $apiKey")
                if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
            }
            val etag = response.headers["etag"]
            val version = response.headers["x-gaston-dataset-version"]
            when (response.status) {
                HttpStatusCode.NotModified -> IrveFrTileCellFetch.NotModified(etag = etag, version = version)
                HttpStatusCode.OK -> {
                    val text = response.bodyAsText()
                    val body = json.decodeFromString(IrveFrTileCell.serializer(), text)
                    IrveFrTileCellFetch.Ok(
                        cell = body.copy(cell = body.cell.ifBlank { cell }),
                        rawJson = text,
                        etag = etag,
                        version = version ?: body.meta?.datasetVersion,
                    )
                }
                HttpStatusCode.NotFound -> IrveFrTileCellFetch.Missing(cell)
                else -> IrveFrTileCellFetch.Error(
                    status = response.status.value,
                    message = response.bodyAsText().take(200),
                )
            }
        }.getOrElse { e ->
            IrveFrTileCellFetch.Error(status = null, message = e.message ?: "network_error")
        }
    }
}

sealed class IrveFrManifestFetch {
    data class Ok(val manifest: IrveFrTilesManifest, val etag: String?) : IrveFrManifestFetch()
    data class NotModified(val etag: String?, val version: String?) : IrveFrManifestFetch()
    data class Error(val status: Int?, val message: String) : IrveFrManifestFetch()
    data object Unavailable : IrveFrManifestFetch()
}

sealed class IrveFrTileCellFetch {
    data class Ok(
        val cell: IrveFrTileCell,
        val rawJson: String,
        val etag: String?,
        val version: String?,
    ) : IrveFrTileCellFetch()

    data class NotModified(val etag: String?, val version: String?) : IrveFrTileCellFetch()
    data class Missing(val cell: String) : IrveFrTileCellFetch()
    data class Error(val status: Int?, val message: String) : IrveFrTileCellFetch()
    data object Unavailable : IrveFrTileCellFetch()
}

@Serializable
data class IrveFrTilesManifest(
    val scheme: String = "geohash",
    val version: String = "",
    @SerialName("generated_at") val generatedAt: String? = null,
    val tiles: List<IrveFrTilesManifestEntry> = emptyList(),
    val split: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class IrveFrTilesManifestEntry(
    val cell: String,
    val precision: Int = 5,
    val hash: String? = null,
    @SerialName("station_count") val stationCount: Int = 0,
)

@Serializable
data class IrveFrTileCell(
    val cell: String = "",
    val stations: List<IrveFrTileStation> = emptyList(),
    val meta: IrveFrTileMeta? = null,
)

@Serializable
data class IrveFrTileMeta(
    @SerialName("dataset_version") val datasetVersion: String? = null,
)

@Serializable
data class IrveFrTileStation(
    val id: String,
    val lat: Double,
    val lon: Double,
    val name: String? = null,
    val operator: String? = null,
    val brand: String? = null,
    val address: String? = null,
    @SerialName("stationId") val stationId: String? = null,
    @SerialName("powerKwMax") val powerKwMax: Double? = null,
    @SerialName("powerTiers") val powerTiers: List<String> = emptyList(),
    val connectors: List<String> = emptyList(),
    @SerialName("chargePointCount") val chargePointCount: Int? = null,
    @SerialName("pdcIds") val pdcIds: List<String> = emptyList(),
    @SerialName("isOnHighway") val isOnHighway: Boolean = false,
    val source: String? = null,
    @SerialName("updatedAt") val updatedAt: String? = null,
)
