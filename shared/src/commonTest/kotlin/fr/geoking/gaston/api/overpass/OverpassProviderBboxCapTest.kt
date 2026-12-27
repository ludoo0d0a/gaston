package fr.geoking.gaston.api.overpass

import fr.geoking.gaston.poi.MapViewport
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiSearchRequest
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OverpassProviderBboxCapTest {

    @Test
    fun capViewportBbox_shrinksHugeViewportToMaxRadius() {
        val viewport = MapViewport(
            zoom = 5f,
            mapWidthPx = 1000,
            mapHeightPx = 1000,
            minLat = 40.0,
            maxLat = 55.0,
            minLng = -5.0,
            maxLng = 10.0,
        )
        val capped = OverpassProvider.capViewportBbox(
            centerLat = 48.85,
            centerLng = 2.35,
            viewport = viewport,
            maxRadiusKm = 30,
        )
        assertNotNull(capped)
        assertTrue(capped.maxLat!! - capped.minLat!! < 1.0) // ~30 km ≈ 0.27°
        assertTrue(capped.maxLng!! - capped.minLng!! < 1.0)
        assertTrue(capped.minLat!! >= 48.85 - 30 / 111.0 - 0.01)
        assertTrue(capped.maxLat!! <= 48.85 + 30 / 111.0 + 0.01)
    }

    @Test
    fun capViewportBbox_leavesSmallViewportUnchanged() {
        val viewport = MapViewport(
            zoom = 14f,
            mapWidthPx = 1000,
            mapHeightPx = 1000,
            minLat = 48.84,
            maxLat = 48.86,
            minLng = 2.34,
            maxLng = 2.36,
        )
        val capped = OverpassProvider.capViewportBbox(48.85, 2.35, viewport, maxRadiusKm = 30)
        assertNotNull(capped)
        assertEquals(48.84, capped.minLat!!, 0.0001)
        assertEquals(48.86, capped.maxLat!!, 0.0001)
        assertEquals(2.34, capped.minLng!!, 0.0001)
        assertEquals(2.36, capped.maxLng!!, 0.0001)
    }

    @Test
    fun search_usesCappedBoundsViaClientQuery() = runBlocking {
        var seenMinLat: Double? = null
        var seenMaxLat: Double? = null
        val engine = MockEngine {
            respond(
                content = """{"elements":[]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        // Parking hits the nodes+ways path (open for override).
        val client = object : OverpassClient(
            HttpClient(engine),
            baseUrl = "https://overpass-api.de/api/interpreter",
            interpreterUrls = listOf("https://overpass-api.de/api/interpreter"),
            minIntervalMs = 0L,
        ) {
            override suspend fun queryNodesAndWaysWithTagFilters(
                latitude: Double,
                longitude: Double,
                radiusKm: Int,
                tagFilters: List<Pair<String, Set<String>>>,
                limit: Int,
                minLat: Double?,
                maxLat: Double?,
                minLng: Double?,
                maxLng: Double?,
            ): List<OverpassElement> {
                seenMinLat = minLat
                seenMaxLat = maxLat
                return emptyList()
            }
        }
        OverpassProvider(client).search(
            PoiSearchRequest(
                latitude = 48.85,
                longitude = 2.35,
                viewport = MapViewport(
                    zoom = 4f,
                    mapWidthPx = 2000,
                    mapHeightPx = 2000,
                    minLat = 35.0,
                    maxLat = 60.0,
                    minLng = -10.0,
                    maxLng = 20.0,
                ),
                categories = setOf(PoiCategory.Parking),
            ),
        )
        assertNotNull(seenMinLat)
        assertNotNull(seenMaxLat)
        assertTrue(seenMinLat!! > 40.0, "minLat=$seenMinLat")
        assertTrue(seenMaxLat!! < 55.0, "maxLat=$seenMaxLat")
    }
}
