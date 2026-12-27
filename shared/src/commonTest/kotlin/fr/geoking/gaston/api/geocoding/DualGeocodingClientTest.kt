package fr.geoking.gaston.api.geocoding

import fr.geoking.gaston.shared.network.RateLimitTracker
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DualGeocodingClientTest {

    @BeforeTest
    fun setUp() {
        RateLimitTracker.reset()
    }

    @Test
    fun autocomplete_usesPhotonOnly_notNominatim() = runBlocking {
        val hosts = mutableListOf<String>()
        val engine = MockEngine { request ->
            hosts += request.url.host
            respond(
                content = photonJson("Photon Place", 48.85, 2.35),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val http = HttpClient(engine)
        val dual = DualGeocodingClient(
            photon = PhotonGeocodingClient(http),
            nominatim = NominatimGeocodingClient(http, minIntervalMs = 0L),
        )
        val results = dual.autocomplete("Paris", limit = 5)
        assertEquals(1, results.size)
        assertEquals(setOf("photon.komoot.io"), hosts.toSet())
        assertTrue("nominatim.openstreetmap.org" !in hosts)
    }

    @Test
    fun searchSubmitted_fallsBackToNominatimWhenPhotonSparse() = runBlocking {
        val hosts = mutableListOf<String>()
        val engine = MockEngine { request ->
            hosts += request.url.host
            when (request.url.host) {
                "photon.komoot.io" -> respond(
                    content = """{"type":"FeatureCollection","features":[]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                else -> respond(
                    content = nominatimJson("Nominatim Place", 48.86, 2.36),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }
        val http = HttpClient(engine)
        val dual = DualGeocodingClient(
            photon = PhotonGeocodingClient(http),
            nominatim = NominatimGeocodingClient(http, minIntervalMs = 0L),
        )
        val results = dual.searchSubmitted("Obscure Address 12", limit = 1)
        assertEquals(1, results.size)
        assertTrue(results.first().label.contains("Nominatim Place"), results.first().label)
        assertTrue("photon.komoot.io" in hosts)
        assertTrue("nominatim.openstreetmap.org" in hosts)
    }

    @Test
    fun searchSubmitted_skipsNominatimWhenPhotonHasEnough() = runBlocking {
        val hosts = mutableListOf<String>()
        val engine = MockEngine { request ->
            hosts += request.url.host
            respond(
                content = photonJson("Enough", 48.85, 2.35),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val http = HttpClient(engine)
        val dual = DualGeocodingClient(
            photon = PhotonGeocodingClient(http),
            nominatim = NominatimGeocodingClient(http, minIntervalMs = 0L),
        )
        val results = dual.searchSubmitted("Tour", limit = 1)
        assertEquals(1, results.size)
        assertEquals(setOf("photon.komoot.io"), hosts.toSet())
    }

    private fun photonJson(name: String, lat: Double, lon: Double) = """
        {
          "type": "FeatureCollection",
          "features": [
            {
              "type": "Feature",
              "geometry": { "type": "Point", "coordinates": [$lon, $lat] },
              "properties": { "name": "$name", "city": "Paris", "country": "France" }
            }
          ]
        }
    """.trimIndent()

    private fun nominatimJson(label: String, lat: Double, lon: Double) = """
        [
          {
            "lat": "$lat",
            "lon": "$lon",
            "display_name": "$label",
            "address": { "road": "$label", "city": "Paris" }
          }
        ]
    """.trimIndent()
}
