package fr.geoking.gaston.api.geocoding

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhotonGeocodingClientTest {

    @Test
    fun geocode_parsesFeatures_andSendsBiasAndLang() = runBlocking {
        var requestedUrl = ""
        val engine = MockEngine { request ->
            requestedUrl = request.url.toString()
            respond(
                content = PHOTON_RESPONSE,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = PhotonGeocodingClient(
            HttpClient(engine),
            language = { "fr" },
        )
        val results = client.geocode(
            query = "Tour Eiffel",
            limit = 3,
            biasLatitude = 48.85,
            biasLongitude = 2.35,
        )
        assertEquals(1, results.size)
        assertEquals(48.8584, results.first().latitude, 0.0001)
        assertEquals(2.2945, results.first().longitude, 0.0001)
        assertTrue(results.first().label.contains("Tour Eiffel"))
        assertTrue(requestedUrl.contains("lat=48.85"))
        assertTrue(requestedUrl.contains("lon=2.35"))
        assertTrue(requestedUrl.contains("lang=fr"))
        assertTrue(requestedUrl.contains("limit=3"))
        assertTrue(requestedUrl.contains("photon.komoot.io"))
    }

    @Test
    fun geocode_emptyQuery_returnsEmptyWithoutNetwork() = runBlocking {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("{}", HttpStatusCode.OK)
        }
        val client = PhotonGeocodingClient(HttpClient(engine))
        assertTrue(client.geocode("  ").isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun parseFeatures_buildsLabelFromProperties() {
        val client = PhotonGeocodingClient(HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }))
        val places = client.parseFeatures(PHOTON_RESPONSE)
        assertEquals(1, places.size)
        assertTrue(places.first().label.startsWith("Tour Eiffel"))
    }

    companion object {
        private val PHOTON_RESPONSE = """
            {
              "type": "FeatureCollection",
              "features": [
                {
                  "type": "Feature",
                  "geometry": { "type": "Point", "coordinates": [2.2945, 48.8584] },
                  "properties": {
                    "name": "Tour Eiffel",
                    "city": "Paris",
                    "country": "France",
                    "osm_key": "tourism",
                    "osm_value": "attraction"
                  }
                }
              ]
            }
        """.trimIndent()
    }
}
