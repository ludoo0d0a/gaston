package fr.geoking.gaston.road

import fr.geoking.gaston.api.radars.GastonRadarTilesApiClient
import fr.geoking.gaston.geo.Geohash
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RadarTileRepositoryTest {

    @Test
    fun geohashEncodeStablePrecision5() {
        // Audun-le-Tiche 51515
        val cell = Geohash.encode(49.457781, 5.961199, 5)
        assertEquals(5, cell.length)
        assertTrue(cell.all { it in "0123456789bcdefghjkmnpqrstuvwxyz" })
    }

    @Test
    fun offlineFirstServesRoomWhenApiDown() = runBlocking {
        val store = InMemoryRadarTileStore()
        val cell = Geohash.encode(49.457781, 5.961199, 5)
        val version = "fixture-v1"
        val payload = """
            {"cell":"$cell","radars":[{"id":"fr_radar_51515","lat":49.457781,"lon":5.961199,"vma":70}],
            "approaches":[{"id":"a1","radar_id":"fr_radar_51515","provider":"osm","provider_feature_id":"w/1",
            "coordinates":[[5.95,49.45],[5.961199,49.457781]],"direction":"toward_radar"}]}
        """.trimIndent()
        store.put(
            CachedRadarTile(
                cell = cell,
                version = version,
                etag = """W/"$version:$cell"""",
                payloadJson = payload,
                fetchedAtMs = 1_000L,
            ),
        )

        val engine = MockEngine { _ ->
            respond(
                content = """{"error":{"code":"down"}}""",
                status = HttpStatusCode.ServiceUnavailable,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = HttpClient(engine)
        val api = GastonRadarTilesApiClient(client, "https://example.test", "test-key")
        val repo = RadarTileRepository(
            apiClient = api,
            store = store,
            clockMs = { 50_000L },
        )

        val bundle = repo.fetchAround(49.457781, 5.961199, radiusKm = 5.0)
        assertTrue(bundle.radars.any { it.id == "fr_radar_51515" }, "cached radar must surface offline")
        assertTrue(repo.status.value.offline || repo.status.value.source.contains("cache"))
        assertTrue(repo.status.value.cellsFromCache >= 1)
    }

    @Test
    fun capsAt200Closest() = runBlocking {
        val store = InMemoryRadarTileStore()
        val cell = "u0u1v"
        val radars = (1..250).joinToString(",") { i ->
            val lat = 49.0 + i * 0.001
            """{"id":"r$i","lat":$lat,"lon":6.0}"""
        }
        val payload = """{"cell":"$cell","radars":[$radars],"approaches":[]}"""
        store.put(
            CachedRadarTile(
                cell = cell,
                version = "v",
                etag = null,
                payloadJson = payload,
                fetchedAtMs = 1L,
            ),
        )
        // Force offline path by unconfigured-looking failures via empty key
        val api = GastonRadarTilesApiClient(HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }), "", "")
        val repo = RadarTileRepository(api, store, clockMs = { 2L }, maxRadars = 200)
        // Seed store with the cell that geohash around will request — use cellsAround
        val around = Geohash.cellsAround(49.1, 6.0, 5.0)
        for (c in around) {
            store.put(
                CachedRadarTile(c, "v", null, payload.replace(cell, c), 1L),
            )
        }
        val bundle = repo.fetchAround(49.1, 6.0, 5.0)
        assertTrue(bundle.radars.size <= 200, "got ${bundle.radars.size}")
    }

    @Test
    fun cell404KeepsStaleRoomApproaches_andDoesNotWipeOldVersion() = runBlocking {
        val store = InMemoryRadarTileStore()
        val lat = 49.20942
        val lon = 6.14550
        val cell = Geohash.encode(lat, lon, 5)
        val oldVersion = "good-v1"
        val newVersion = "my5byrvr-tiles"
        val payload = """
            {"cell":"$cell","radars":[{"id":"fr_dz_227674","lat":$lat,"lon":$lon,"vma":50}],
            "approaches":[{"id":"a1","radar_id":"fr_dz_227674","provider":"osm","provider_feature_id":"w/1",
            "coordinates":[[${lon - 0.01},${lat - 0.01}],[$lon,$lat]],"direction":"toward_radar"}]}
        """.trimIndent()
        for (c in Geohash.cellsAround(lat, lon, 5.0)) {
            store.put(
                CachedRadarTile(
                    cell = c,
                    version = oldVersion,
                    etag = """W/"$oldVersion:$c"""",
                    payloadJson = payload.replace(cell, c),
                    fetchedAtMs = 1_000L,
                ),
            )
        }

        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/v1/tiles/manifest") -> respond(
                    """{"scheme":"geohash","version":"$newVersion","tiles":[]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                path.contains("/v1/tiles/") -> respond(
                    """{"error":{"code":"no_tile"}}""",
                    HttpStatusCode.NotFound,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        }
        val api = GastonRadarTilesApiClient(HttpClient(engine), "https://example.test", "test-key")
        val repo = RadarTileRepository(api, store, clockMs = { 50_000L })

        val bundle = repo.fetchAround(lat, lon, radiusKm = 5.0)
        assertTrue(bundle.approaches.isNotEmpty(), "stale approaches must survive 404")
        assertTrue(bundle.radars.any { it.id == "fr_dz_227674" })
        assertEquals("room-cache", bundle.source)
        assertEquals("tiles_404_using_stale_cache", repo.status.value.lastError)
        assertTrue(
            store.getLatest(cell)?.version == oldVersion,
            "old Room version must not be wiped on all-404",
        )
    }

    @Test
    fun allCells404WithNoCache_marksNetworkErrorNotEmptySuccess() = runBlocking {
        val store = InMemoryRadarTileStore()
        val lat = 49.20942
        val lon = 6.14550
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/v1/tiles/manifest") -> respond(
                    """{"scheme":"geohash","version":"orphan-v","tiles":[]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                path.contains("/v1/tiles/") -> respond(
                    """{"error":{"code":"no_tile"}}""",
                    HttpStatusCode.NotFound,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        }
        val api = GastonRadarTilesApiClient(HttpClient(engine), "https://example.test", "test-key")
        val repo = RadarTileRepository(api, store, clockMs = { 1L })

        val bundle = repo.fetchAround(lat, lon, radiusKm = 5.0)
        assertTrue(bundle.approaches.isEmpty())
        assertEquals("empty", bundle.source)
        assertEquals("tiles_all_missing", repo.status.value.lastError)
        assertEquals(RoadGeometryFailureKind.Network, repo.status.value.lastFailureKind)
    }
}
