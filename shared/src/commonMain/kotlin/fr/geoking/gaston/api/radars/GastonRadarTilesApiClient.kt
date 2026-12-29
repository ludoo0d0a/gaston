package fr.geoking.gaston.api.radars

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Client for Gaston Worker tile endpoints:
 * - [GET /v1/tiles/manifest]
 * - [GET /v1/tiles/{geohash}]
 *
 * Authenticated with mobile [apiKey] (APP_API_KEY). Supports ETag / 304.
 */
class GastonRadarTilesApiClient(
    private val client: HttpClient,
    private val baseUrl: String,
    private val apiKey: String,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    suspend fun fetchManifest(ifNoneMatch: String? = null): TileManifestFetch {
        if (!isConfigured) return TileManifestFetch.Unavailable
        val url = baseUrl.trimEnd('/') + "/v1/tiles/manifest"
        return runCatching {
            val response = client.get(url) {
                header("Authorization", "Bearer $apiKey")
                if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
            }
            val etag = response.headers["etag"]
            val version = response.headers["x-gaston-dataset-version"]
            when (response.status) {
                HttpStatusCode.NotModified -> TileManifestFetch.NotModified(etag = etag, version = version)
                HttpStatusCode.OK -> {
                    val body = json.decodeFromString(RadarTilesManifest.serializer(), response.bodyAsText())
                    TileManifestFetch.Ok(body, etag = etag)
                }
                else -> {
                    val retryAfter = response.headers["Retry-After"]
                    TileManifestFetch.Error(
                        status = response.status.value,
                        message = appendRetryAfter(response.bodyAsText().take(200), retryAfter),
                    )
                }
            }
        }.getOrElse { e ->
            TileManifestFetch.Error(status = null, message = e.message ?: "network_error")
        }
    }

    suspend fun fetchTile(
        cell: String,
        ifNoneMatch: String? = null,
    ): TileCellFetch {
        if (!isConfigured) return TileCellFetch.Unavailable
        val url = baseUrl.trimEnd('/') + "/v1/tiles/" + cell
        return runCatching {
            val response = client.get(url) {
                header("Authorization", "Bearer $apiKey")
                if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
            }
            val etag = response.headers["etag"]
            val version = response.headers["x-gaston-dataset-version"]
            when (response.status) {
                HttpStatusCode.NotModified -> TileCellFetch.NotModified(etag = etag, version = version)
                HttpStatusCode.OK -> {
                    val text = response.bodyAsText()
                    val body = json.decodeFromString(RadarTileCell.serializer(), text)
                    TileCellFetch.Ok(
                        cell = body.copy(cell = body.cell.ifBlank { cell }),
                        rawJson = text,
                        etag = etag,
                        version = version ?: body.datasetVersion,
                    )
                }
                HttpStatusCode.NotFound -> TileCellFetch.Missing(cell)
                else -> {
                    val retryAfter = response.headers["Retry-After"]
                    TileCellFetch.Error(
                        status = response.status.value,
                        message = appendRetryAfter(response.bodyAsText().take(200), retryAfter),
                    )
                }
            }
        }.getOrElse { e ->
            TileCellFetch.Error(status = null, message = e.message ?: "network_error")
        }
    }

    companion object {
        internal fun appendRetryAfter(message: String, retryAfterHeader: String?): String {
            val seconds = retryAfterHeader?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return message
            return if (message.contains("retry-after", ignoreCase = true)) {
                message
            } else {
                "$message retry-after:$seconds"
            }
        }
    }
}

sealed class TileManifestFetch {
    data class Ok(val manifest: RadarTilesManifest, val etag: String?) : TileManifestFetch()
    data class NotModified(val etag: String?, val version: String?) : TileManifestFetch()
    data class Error(val status: Int?, val message: String) : TileManifestFetch()
    data object Unavailable : TileManifestFetch()
}

sealed class TileCellFetch {
    data class Ok(
        val cell: RadarTileCell,
        val rawJson: String,
        val etag: String?,
        val version: String?,
    ) : TileCellFetch()

    data class NotModified(val etag: String?, val version: String?) : TileCellFetch()
    data class Missing(val cell: String) : TileCellFetch()
    data class Error(val status: Int?, val message: String) : TileCellFetch()
    data object Unavailable : TileCellFetch()
}

@Serializable
data class RadarTilesManifest(
    val scheme: String = "geohash",
    val version: String = "",
    @SerialName("generated_at") val generatedAt: String? = null,
    val tiles: List<RadarTilesManifestEntry> = emptyList(),
    val split: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class RadarTilesManifestEntry(
    val cell: String,
    val precision: Int = 5,
    val hash: String? = null,
    @SerialName("radar_count") val radarCount: Int = 0,
)

@Serializable
data class RadarTileCell(
    val cell: String = "",
    val radars: List<RadarTileRadar> = emptyList(),
    val approaches: List<RadarRoadsApproach> = emptyList(),
    @SerialName("dataset_version") val datasetVersion: String? = null,
)

@Serializable
data class RadarTileRadar(
    val id: String,
    val lat: Double,
    val lon: Double,
    val vma: Int? = null,
    val type: String? = null,
    val bidirectional: Boolean? = null,
    val country: String? = null,
    val source: String? = null,
    val category: String? = null,
    @SerialName("address_label") val addressLabel: String? = null,
)
