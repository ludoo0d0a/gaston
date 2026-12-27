package fr.geoking.gaston.api.geocoding

import fr.geoking.gaston.shared.network.NetworkException
import fr.geoking.gaston.shared.network.RateLimitTracker
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.cos

/**
 * Global geocoding using OpenStreetMap Nominatim with detailed street and address extraction.
 * Reserved for **submitted** searches (not live autocomplete — use Photon for that).
 *
 * Enforces at most ~1 request / [minIntervalMs] and cools down on HTTP 429 / 403 / 509.
 *
 * Docs: https://nominatim.org/release-docs/latest/api/Search/
 * Usage policy: https://operations.osmfoundation.org/policies/nominatim/
 */
class NominatimGeocodingClient(
    private val client: HttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
    /** Minimum gap between Nominatim network calls (policy: max 1 req/s). 0 disables. */
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val rateLimitCooldownMs: Long = DEFAULT_RATE_LIMIT_COOLDOWN_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) : GeocodingClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var lastRequestEndMs: Long = 0L

    override suspend fun geocode(
        query: String,
        limit: Int,
        biasLatitude: Double?,
        biasLongitude: Double?
    ): List<GeocodedPlace> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()

        if (RateLimitTracker.isRateLimited(baseUrl)) {
            throw NetworkException(429, RateLimitTracker.cooldownMessage(baseUrl))
        }

        val url = buildString {
            append("${baseUrl}?q=${q.encodeURLParameter()}&limit=$limit&format=jsonv2&addressdetails=1")
            if (biasLatitude != null && biasLongitude != null) {
                // viewbox = west, north, east, south — boosts results inside the box without bounded=1
                val dLat = 0.45
                val cosLat = cos(PI * biasLatitude / 180.0).coerceAtLeast(0.25)
                val dLon = 0.45 / cosLat
                val left = biasLongitude - dLon
                val right = biasLongitude + dLon
                val top = biasLatitude + dLat
                val bottom = biasLatitude - dLat
                append("&viewbox=$left,$top,$right,$bottom")
            }
        }

        return mutex.withLock {
            if (RateLimitTracker.isRateLimited(baseUrl)) {
                throw NetworkException(429, RateLimitTracker.cooldownMessage(baseUrl))
            }
            maybeDelayForMinInterval()
            val response = try {
                client.get(url) {
                    // Nominatim requires a User-Agent
                    header("User-Agent", "gaston-App (contact@geoking.fr)")
                }
            } finally {
                lastRequestEndMs = nowMs()
            }
            val body = response.bodyAsText()
            val code = response.status.value
            when (code) {
                200 -> Unit
                429, 403, 509 -> {
                    RateLimitTracker.recordRateLimit(
                        baseUrl,
                        retryAfterHeader = response.headers["Retry-After"],
                        defaultCooldownMs = rateLimitCooldownMs,
                        responseBody = body,
                    )
                    throw NetworkException(code, "Geocoding error: $body")
                }
                else -> throw NetworkException(code, "Geocoding error: $body")
            }

            val results = json.parseToJsonElement(body).jsonArray
            results.mapNotNull { element ->
                val obj = element.jsonObject
                val lat = obj["lat"]?.jsonPrimitive?.content?.toDoubleOrNull()
                val lon = obj["lon"]?.jsonPrimitive?.content?.toDoubleOrNull()
                if (lat == null || lon == null) return@mapNotNull null

                val addressObj = obj["address"]?.jsonObject
                val road = addressObj?.get("road")?.jsonPrimitive?.content
                    ?: addressObj?.get("pedestrian")?.jsonPrimitive?.content
                    ?: addressObj?.get("street")?.jsonPrimitive?.content
                val houseNumber = addressObj?.get("house_number")?.jsonPrimitive?.content
                val suburb = addressObj?.get("suburb")?.jsonPrimitive?.content
                    ?: addressObj?.get("neighbourhood")?.jsonPrimitive?.content
                val city = addressObj?.get("city")?.jsonPrimitive?.content
                    ?: addressObj?.get("town")?.jsonPrimitive?.content
                    ?: addressObj?.get("village")?.jsonPrimitive?.content

                val streetPart = listOfNotNull(houseNumber, road).joinToString(" ").ifBlank { null }
                val formattedLabel = listOfNotNull(streetPart, suburb, city)
                    .joinToString(", ")
                    .ifBlank { null }
                    ?: obj["display_name"]?.jsonPrimitive?.content
                    ?: q

                GeocodedPlace(label = formattedLabel, latitude = lat, longitude = lon)
            }
        }
    }

    private suspend fun maybeDelayForMinInterval() {
        if (minIntervalMs <= 0L || lastRequestEndMs <= 0L) return
        val waitMs = lastRequestEndMs + minIntervalMs - nowMs()
        if (waitMs > 0L) delay(waitMs)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://nominatim.openstreetmap.org/search"
        /** OSM Nominatim policy: absolute max 1 request per second. */
        const val DEFAULT_MIN_INTERVAL_MS = 1_100L
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 600_000L
    }
}
