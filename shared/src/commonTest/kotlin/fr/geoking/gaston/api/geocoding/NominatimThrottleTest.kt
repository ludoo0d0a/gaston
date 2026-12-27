package fr.geoking.gaston.api.geocoding

import fr.geoking.gaston.shared.network.NetworkException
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
import kotlin.time.TimeSource

class NominatimThrottleTest {

    @BeforeTest
    fun setUp() {
        RateLimitTracker.reset()
    }

    @Test
    fun geocode_spacesConsecutiveCalls_byMinInterval() = runBlocking {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond(
                content = """[{"lat":"48.85","lon":"2.35","display_name":"X","address":{}}]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = NominatimGeocodingClient(
            HttpClient(engine),
            minIntervalMs = 200L,
        )
        val mark = TimeSource.Monotonic.markNow()
        client.geocode("a", limit = 1)
        client.geocode("b", limit = 1)
        val elapsedMs = mark.elapsedNow().inWholeMilliseconds
        assertEquals(2, calls)
        assertTrue(elapsedMs >= 180L, "elapsed=$elapsedMs")
    }

    @Test
    fun geocode_on429_recordsCooldown_andBlocksNextCall() = runBlocking {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond(
                content = "Rate limited",
                status = HttpStatusCode.TooManyRequests,
                headers = headersOf(HttpHeaders.ContentType, "text/plain"),
            )
        }
        val client = NominatimGeocodingClient(
            HttpClient(engine),
            minIntervalMs = 0L,
            rateLimitCooldownMs = 60_000L,
        )
        val first = assertFailsWith<NetworkException> { client.geocode("x", limit = 1) }
        assertEquals(429, first.httpCode)
        assertTrue(RateLimitTracker.isRateLimited(NominatimGeocodingClient.DEFAULT_BASE_URL))

        val second = assertFailsWith<NetworkException> { client.geocode("y", limit = 1) }
        assertEquals(429, second.httpCode)
        assertEquals(1, calls)
    }

    @Test
    fun geocode_on403_recordsCooldown() = runBlocking {
        val engine = MockEngine {
            respond("Forbidden", HttpStatusCode.Forbidden)
        }
        val client = NominatimGeocodingClient(
            HttpClient(engine),
            minIntervalMs = 0L,
            rateLimitCooldownMs = 30_000L,
        )
        val ex = assertFailsWith<NetworkException> { client.geocode("x", limit = 1) }
        assertEquals(403, ex.httpCode)
        assertTrue(RateLimitTracker.isRateLimited(NominatimGeocodingClient.DEFAULT_BASE_URL))
    }
}
