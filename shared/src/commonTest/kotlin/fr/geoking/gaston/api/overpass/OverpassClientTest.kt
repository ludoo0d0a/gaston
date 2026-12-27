package fr.geoking.gaston.api.overpass

import fr.geoking.gaston.shared.network.NetworkException
import fr.geoking.gaston.shared.network.RateLimitPlugin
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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OverpassClientTest {

    @BeforeTest
    fun setUp() {
        RateLimitTracker.reset()
    }

    @Test
    fun queryNodes_sendsIdentifyingUserAgent_andWildcardAccept() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals(OVERPASS_USER_AGENT, request.headers[HttpHeaders.UserAgent])
            assertEquals("*/*", request.headers[HttpHeaders.Accept])
            respond(
                content = NODE_RESPONSE,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY),
            minIntervalMs = 0L,
        )
        val elements = client.queryNodes(
            latitude = 48.85,
            longitude = 2.35,
            radiusKm = 1,
            amenityValues = setOf("fuel"),
            limit = 1
        )
        assertEquals(1, elements.size)
        assertEquals(1L, elements.first().id)
        assertEquals("Test Pump", elements.first().name())
    }

    @Test
    fun executeQuery_on429_recordsCooldownFromBody_andBlocksNextCall() = runBlocking {
        var callCount = 0
        val engine = MockEngine {
            callCount++
            respond(
                content = "Rate limited (cooldown 59 s remaining). Try again later.",
                status = HttpStatusCode.TooManyRequests,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }
        // Production uses the shared HttpClient with RateLimitPlugin; mirror that here.
        val httpClient = HttpClient(engine) {
            install(RateLimitPlugin)
        }
        val client = OverpassClient(
            httpClient,
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY),
            minIntervalMs = 0L,
        )

        val first = assertFailsWith<NetworkException> {
            client.queryNodes(
                latitude = 48.85,
                longitude = 2.35,
                radiusKm = 1,
                amenityValues = setOf("fuel"),
                limit = 1,
            )
        }
        assertEquals(429, first.httpCode)
        assertTrue(first.message!!.contains("cooldown 59 s remaining"))
        assertTrue(RateLimitTracker.isRateLimited("overpass-api.de"))
        assertEquals(1, callCount)

        val second = assertFailsWith<NetworkException> {
            client.queryNodes(
                latitude = 48.85,
                longitude = 2.35,
                radiusKm = 1,
                amenityValues = setOf("fuel"),
                limit = 1,
            )
        }
        assertEquals(429, second.httpCode)
        assertTrue(second.message!!.contains("cooldown"))
        assertTrue(second.message!!.contains("s remaining"))
        assertEquals(1, callCount) // no network flood while cooling down
    }

    @Test
    fun executeQuery_on502_triesNextMirror_andSucceeds() = runBlocking {
        val hostsHit = mutableListOf<String>()
        val engine = MockEngine { request ->
            val host = request.url.host
            hostsHit += host
            when (host) {
                "overpass-api.de" -> respond(
                    content = "All query workers are busy",
                    status = HttpStatusCode.BadGateway,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
                else -> respond(
                    content = NODE_RESPONSE,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY, KUMI),
            minIntervalMs = 0L,
        )
        val elements = client.queryNodes(
            latitude = 48.85,
            longitude = 2.35,
            radiusKm = 1,
            amenityValues = setOf("fuel"),
            limit = 1,
        )
        assertEquals(1, elements.size)
        assertEquals(listOf("overpass-api.de", "overpass.kumi.systems"), hostsHit)
        assertTrue(RateLimitTracker.isRateLimited("overpass-api.de"))
        assertTrue(!RateLimitTracker.isRateLimited("overpass.kumi.systems"))
    }

    @Test
    fun executeQuery_on502_allMirrors_coolsDown_andBlocksNextCall() = runBlocking {
        var callCount = 0
        val engine = MockEngine {
            callCount++
            respond(
                content = "All query workers are busy",
                status = HttpStatusCode.BadGateway,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY, KUMI),
            minIntervalMs = 0L,
        )

        val first = assertFailsWith<NetworkException> {
            client.queryNodes(
                latitude = 48.85,
                longitude = 2.35,
                radiusKm = 1,
                amenityValues = setOf("fuel"),
                limit = 1,
            )
        }
        assertEquals(502, first.httpCode)
        assertEquals(2, callCount)
        assertTrue(RateLimitTracker.isRateLimited("overpass-api.de"))
        assertTrue(RateLimitTracker.isRateLimited("overpass.kumi.systems"))

        val second = assertFailsWith<NetworkException> {
            client.queryNodes(
                latitude = 48.85,
                longitude = 2.35,
                radiusKm = 1,
                amenityValues = setOf("fuel"),
                limit = 1,
            )
        }
        assertEquals(429, second.httpCode)
        assertTrue(second.message!!.contains("cooldown"))
        assertEquals(2, callCount) // no network flood while all mirrors cool down
    }

    @Test
    fun executeQuery_htmlErrorOn200_failsOver_andCoolsDownMirror() = runBlocking {
        val hostsHit = mutableListOf<String>()
        val engine = MockEngine { request ->
            hostsHit += request.url.host
            when (request.url.host) {
                "overpass-api.de" -> respond(
                    content = "<!DOCTYPE html><html><body>Error</body></html>",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "text/html"),
                )
                else -> respond(
                    content = NODE_RESPONSE,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY, KUMI),
            minIntervalMs = 0L,
        )
        val elements = client.queryNodes(
            latitude = 48.85,
            longitude = 2.35,
            radiusKm = 1,
            amenityValues = setOf("fuel"),
            limit = 1,
        )
        assertEquals(1, elements.size)
        assertEquals(listOf("overpass-api.de", "overpass.kumi.systems"), hostsHit)
        assertTrue(RateLimitTracker.isRateLimited("overpass-api.de"))
    }

    @Test
    fun executeQuery_remarkTimeoutOn200_failsOver_andCoolsDownMirror() = runBlocking {
        val hostsHit = mutableListOf<String>()
        val engine = MockEngine { request ->
            hostsHit += request.url.host
            when (request.url.host) {
                "overpass-api.de" -> respond(
                    content = """{"remark":"runtime error: Query timed out in 'query' at line 1.","elements":[]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                else -> respond(
                    content = NODE_RESPONSE,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY, PRIVATE_COFFEE),
            minIntervalMs = 0L,
        )
        val elements = client.queryNodes(
            latitude = 48.85,
            longitude = 2.35,
            radiusKm = 1,
            amenityValues = setOf("fuel"),
            limit = 1,
        )
        assertEquals(1, elements.size)
        assertEquals(listOf("overpass-api.de", "overpass.private.coffee"), hostsHit)
        assertTrue(RateLimitTracker.isRateLimited("overpass-api.de"))
    }

    @Test
    fun defaultInterpreterUrls_areDistinctOperators() {
        val hosts = OverpassClient.DEFAULT_INTERPRETER_URLS.map {
            RateLimitTracker.extractHost(it)
        }.toSet()
        assertEquals(
            setOf("overpass-api.de", "overpass.kumi.systems", "overpass.private.coffee"),
            hosts,
        )
        assertTrue("lz4.overpass-api.de" !in hosts)
        assertTrue("z.overpass-api.de" !in hosts)
    }

    @Test
    fun isHtmlErrorBody_and_hasErrorRemark_detectDisguisedFailures() {
        assertTrue(OverpassClient.isHtmlErrorBody("<!DOCTYPE html><html></html>"))
        assertTrue(OverpassClient.isHtmlErrorBody("  <html><body>busy</body></html>"))
        assertTrue(!OverpassClient.isHtmlErrorBody(NODE_RESPONSE))
        assertTrue(
            OverpassClient.hasErrorRemark(
                """{"remark":"runtime error: Query timed out","elements":[]}""",
            ),
        )
        assertTrue(
            OverpassClient.hasErrorRemark(
                """{"remark":"Out of memory error","elements":[]}""",
            ),
        )
        assertTrue(!OverpassClient.hasErrorRemark("""{"elements":[]}"""))
    }

    @Test
    fun executeQuery_on429_usesLongCooldown() = runBlocking {
        val engine = MockEngine {
            respond(
                content = "Too Many Requests",
                status = HttpStatusCode.TooManyRequests,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY),
            minIntervalMs = 0L,
        )
        assertFailsWith<NetworkException> {
            client.queryNodes(48.85, 2.35, 1, setOf("fuel"), 1)
        }
        assertTrue(RateLimitTracker.isRateLimited("overpass-api.de"))
        val remaining = RateLimitTracker.getRemainingCooldownMs("overpass-api.de")
        // Default rate-limit cooldown is ~10 minutes (allow small clock skew).
        assertTrue(remaining > 9 * 60 * 1000L, "remaining=$remaining")
    }

    @Test
    fun queryNodesWithTagFilters_emptyFilter_returnsEmptyListWithoutNetworkCall() = runBlocking {
        var callCount = 0
        val engine = MockEngine {
            callCount++
            respond(content = "{}", status = HttpStatusCode.OK)
        }
        val client = OverpassClient(HttpClient(engine), minIntervalMs = 0L)
        val result = client.queryNodesWithTagFilters(
            latitude = 48.85,
            longitude = 2.35,
            tagFilters = emptyList()
        )
        assertTrue(result.isEmpty())
        assertEquals(0, callCount)
    }

    @Test
    fun queryDrivableRoadWaysInBbox_invalidBbox_returnsEmptyListWithoutNetworkCall() = runBlocking {
        var callCount = 0
        val engine = MockEngine {
            callCount++
            respond(content = "{}", status = HttpStatusCode.OK)
        }
        val client = OverpassClient(HttpClient(engine), minIntervalMs = 0L)
        val result = client.queryDrivableRoadWaysInBbox(
            minLat = 48.86,
            minLon = 2.35,
            maxLat = 48.85, // maxLat <= minLat
            maxLon = 2.36
        )
        assertTrue(result.isEmpty())
        assertEquals(0, callCount)
    }

    @Test
    fun executeQuery_checksRateLimitTrackerBeforeCall() = runBlocking {
        RateLimitTracker.recordRateLimit("overpass-api.de", defaultCooldownMs = 30_000L)
        var callCount = 0
        val engine = MockEngine {
            callCount++
            respond(content = "{}", status = HttpStatusCode.OK)
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY),
            minIntervalMs = 0L
        )
        val ex = assertFailsWith<NetworkException> {
            client.queryNodes(
                latitude = 48.85,
                longitude = 2.35,
                radiusKm = 1,
                amenityValues = setOf("fuel")
            )
        }
        assertEquals(429, ex.httpCode)
        assertEquals(0, callCount)
    }

    @Test
    fun queryDrivableRoadWaysInBbox_parsesWayGeometries() = runBlocking {
        val json = """
            {
              "elements": [
                {
                  "type": "way",
                  "id": 12345,
                  "geometry": [
                    { "lat": 48.8566, "lon": 2.3522 },
                    { "lat": 48.8570, "lon": 2.3530 }
                  ],
                  "tags": {
                    "highway": "primary",
                    "name": "Boulevard Saint-Germain"
                  }
                }
              ]
            }
        """.trimIndent()
        val engine = MockEngine { request ->
            respond(
                content = json,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val client = OverpassClient(
            HttpClient(engine),
            baseUrl = PRIMARY,
            interpreterUrls = listOf(PRIMARY),
            minIntervalMs = 0L,
        )
        val ways = client.queryDrivableRoadWaysInBbox(48.85, 2.35, 48.86, 2.36)
        assertEquals(1, ways.size)
        val way = ways.first()
        assertEquals(12345L, way.id)
        assertEquals("primary", way.tags["highway"])
        assertEquals("Boulevard Saint-Germain", way.tags["name"])
        assertEquals(2, way.points.size)
        assertEquals(48.8566 to 2.3522, way.points[0])
        assertEquals(48.8570 to 2.3530, way.points[1])
    }

    @Test
    fun overpassElement_streetAndAddressExtraction_formatsDetailedAddress() {
        val element = OverpassElement(
            id = 100L,
            lat = 48.85,
            lon = 2.35,
            tags = mapOf(
                "addr:housenumber" to "12",
                "addr:street" to "Rue de Rivoli",
                "addr:postcode" to "75001",
                "addr:city" to "Paris"
            )
        )
        assertEquals("Rue de Rivoli", element.street())
        assertEquals("12 Rue de Rivoli, 75001 Paris", element.address())
    }

    companion object {
        private const val PRIMARY = "https://overpass-api.de/api/interpreter"
        private const val KUMI = "https://overpass.kumi.systems/api/interpreter"
        private const val PRIVATE_COFFEE = "https://overpass.private.coffee/api/interpreter"

        private val NODE_RESPONSE = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 1,
                  "lat": 48.85,
                  "lon": 2.35,
                  "tags": { "amenity": "fuel", "name": "Test Pump" }
                }
              ]
            }
        """.trimIndent()
    }
}
