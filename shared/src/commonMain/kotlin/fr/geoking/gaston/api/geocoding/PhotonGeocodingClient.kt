package fr.geoking.gaston.api.geocoding

import fr.geoking.gaston.shared.network.NetworkException
import fr.geoking.gaston.shared.platform.getSystemLanguage
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Autocomplete-friendly geocoding via [Photon](https://photon.komoot.io/) (Komoot).
 * Suitable for live typing; Nominatim remains reserved for submitted searches.
 *
 * Docs: https://github.com/komoot/photon
 */
class PhotonGeocodingClient(
    private val client: HttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val language: () -> String = { getSystemLanguage() },
) : GeocodingClient {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun geocode(
        query: String,
        limit: Int,
        biasLatitude: Double?,
        biasLongitude: Double?,
    ): List<GeocodedPlace> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()

        val lang = language().takeIf { it.isNotBlank() } ?: "en"
        val url = buildString {
            append("${baseUrl.trimEnd('/')}?q=${q.encodeURLParameter()}")
            append("&limit=${limit.coerceIn(1, 20)}")
            append("&lang=${lang.encodeURLParameter()}")
            if (biasLatitude != null && biasLongitude != null) {
                append("&lat=$biasLatitude&lon=$biasLongitude")
            }
        }
        val response = client.get(url) {
            header("User-Agent", "gaston-App (contact@geoking.fr)")
        }
        val body = response.bodyAsText()
        if (response.status.value != 200) {
            throw NetworkException(response.status.value, "Photon geocoding error: $body")
        }
        return parseFeatures(body, fallbackLabel = q)
    }

    fun parseFeatures(body: String, fallbackLabel: String = ""): List<GeocodedPlace> {
        val root = json.parseToJsonElement(body).jsonObject
        val features = root["features"]?.jsonArray ?: return emptyList()
        return features.mapNotNull { feature ->
            val obj = feature.jsonObject
            val geometry = obj["geometry"]?.jsonObject
            val coords = geometry?.get("coordinates")?.jsonArray
            val lon = coords?.getOrNull(0)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            val lat = coords?.getOrNull(1)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            if (lat == null || lon == null) return@mapNotNull null
            val props = obj["properties"]?.jsonObject
            val label = props?.get("name")?.jsonPrimitive?.contentOrNull
                ?.let { name ->
                    val city = props["city"]?.jsonPrimitive?.contentOrNull
                        ?: props["town"]?.jsonPrimitive?.contentOrNull
                        ?: props["village"]?.jsonPrimitive?.contentOrNull
                        ?: props["county"]?.jsonPrimitive?.contentOrNull
                    val state = props["state"]?.jsonPrimitive?.contentOrNull
                    val country = props["country"]?.jsonPrimitive?.contentOrNull
                    listOfNotNull(name, city, state, country)
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(", ")
                }
                ?: props?.get("street")?.jsonPrimitive?.contentOrNull
                ?: fallbackLabel
            if (label.isBlank()) return@mapNotNull null
            GeocodedPlace(label = label, latitude = lat, longitude = lon)
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://photon.komoot.io/api/"
    }
}
