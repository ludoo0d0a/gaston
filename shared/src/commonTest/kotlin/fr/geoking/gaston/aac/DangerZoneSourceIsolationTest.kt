package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.GastonRadarTilesApiClient
import fr.geoking.gaston.api.radars.LufopOpenSpeedCamClient
import fr.geoking.gaston.api.radars.LuxembourgRadarsClient
import fr.geoking.gaston.geo.Geohash
import fr.geoking.gaston.road.InMemoryRadarTileStore
import fr.geoking.gaston.road.RadarTileRepository
import fr.geoking.gaston.road.TileRoadGeometrySource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * GAS-36: a hanging / failing Luxembourg geoportail feed must not block Worker
 * tiles, French (Lufop) radars, corridor matching, or recalculate.
 *
 * Geographic gate: Metz (r=20) must never contact LU. Soft-fail coverage uses
 * Thionville with r=20, where the circle intersects Luxembourg.
 */
class DangerZoneSourceIsolationTest {

    private val metzLat = 49.20944
    private val metzLon = 6.14553
    private val thionvilleLat = 49.36
    private val thionvilleLon = 6.17
    // Maizières radar (Metz tests) and a Thionville-local radar (border soft-fail tests).
    private val radarLat = 49.21010
    private val radarLon = 6.14620
    private val thionvilleRadarLat = 49.3580
    private val thionvilleRadarLon = 6.1680
    private val lufopId = "51555"
    private val thionvilleLufopId = "52001"
    private val tileRadarId = "fr_radar_$lufopId"
    private val thionvilleTileRadarId = "fr_radar_$thionvilleLufopId"

    private enum class LuMode { ErrorIfHit, Hang, GatewayTimeout }

    @BeforeTest
    fun setUp() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    private fun lufopJson(includeThionville: Boolean): String {
        val items = mutableListOf(
            """{"ID":"$lufopId","type":"ville","vitesse":"50","lat":$radarLat,"lng":$radarLon,
          "name":"Radar ville 50","commune":"Maizières-lès-Metz","voie":"D953"}""",
        )
        if (includeThionville) {
            items += """{"ID":"$thionvilleLufopId","type":"ville","vitesse":"50","lat":$thionvilleRadarLat,"lng":$thionvilleRadarLon,
          "name":"Radar ville 50","commune":"Thionville","voie":"N53"}"""
        }
        return "[${items.joinToString(",")}]"
    }

    private fun approachJson(
        id: String,
        tileId: String,
        lat: Double,
        lon: Double,
    ): String {
        val southLat = lat - 0.003
        return """
          {
            "id":"ap_$id",
            "radar_id":"$tileId",
            "provider":"osm",
            "provider_feature_id":"w/$id",
            "road_class":"secondary",
            "direction":"toward_radar",
            "approach_bearing_deg":10.0,
            "coordinates":[[$lon,$southLat],[$lon,$lat]]
          }
        """.trimIndent()
    }

    private fun tileJson(cell: String, lat: Double, lon: Double, tileId: String, rawId: String): String = """
        {
          "cell":"$cell",
          "dataset_version":"metz-v1",
          "radars":[{"id":"$tileId","lat":$lat,"lon":$lon,"vma":50,"type":"FIXE"}],
          "approaches":[${approachJson(rawId, tileId, lat, lon)}]
        }
    """.trimIndent()

    private fun engine(luMode: LuMode, luHits: IntArray, includeThionvilleRadar: Boolean): MockEngine {
        val metzCell = Geohash.encode(radarLat, radarLon, 5)
        val thionCell = Geohash.encode(thionvilleRadarLat, thionvilleRadarLon, 5)
        val metzTile = tileJson(metzCell, radarLat, radarLon, tileRadarId, lufopId)
        val thionTile = tileJson(
            thionCell,
            thionvilleRadarLat,
            thionvilleRadarLon,
            thionvilleTileRadarId,
            thionvilleLufopId,
        )
        val cells = listOfNotNull(metzCell, thionCell.takeIf { includeThionvilleRadar }).distinct()
        val manifestTiles = cells.joinToString(",") {
            """{"cell":"$it","precision":5,"radar_count":1}"""
        }
        return MockEngine { request ->
            val host = request.url.host
            val path = request.url.encodedPath
            when {
                host.contains("geoportail") -> {
                    luHits[0]++
                    when (luMode) {
                        LuMode.ErrorIfHit -> error("geoportail must not be contacted")
                        LuMode.Hang -> {
                            delay(60_000)
                            respond("{}", HttpStatusCode.OK)
                        }
                        LuMode.GatewayTimeout -> respond(
                            "gateway timeout",
                            HttpStatusCode.GatewayTimeout,
                            headersOf(HttpHeaders.ContentType, "text/plain"),
                        )
                    }
                }
                path.endsWith("/v1/tiles/manifest") -> respond(
                    """{"scheme":"geohash","version":"metz-v1","tiles":[$manifestTiles]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                path.contains("/v1/tiles/") -> {
                    val cell = path.substringAfterLast('/').substringBefore('?')
                    val body = when (cell) {
                        thionCell -> thionTile
                        else -> metzTile
                    }
                    respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                host.contains("lufop") -> respond(
                    lufopJson(includeThionvilleRadar),
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respondError(HttpStatusCode.NotFound)
            }
        }
    }

    private fun repo(
        http: HttpClient,
        lu: LuxembourgRadarsClient = LuxembourgRadarsClient(
            client = http,
            geoJsonUrl = "https://data.geoportail.lu/radar",
            requestTimeoutMs = 200L,
        ),
        tileRepo: RadarTileRepository = RadarTileRepository(
            GastonRadarTilesApiClient(http, "https://gaston-api.test", "valid-key"),
            InMemoryRadarTileStore(),
        ),
    ): Pair<DangerZoneRepository, RadarTileRepository> {
        val repository = DangerZoneRepository(
            lufopOpenSpeedCamClient = LufopOpenSpeedCamClient(
                client = http,
                apiKey = "test-key",
                baseUrl = "https://api.lufop.net/api",
                minNetworkIntervalMs = 0L,
            ),
            luxembourgRadarsClient = lu,
            roadGeometryRepository = TileRoadGeometrySource(tileRepo),
        )
        return repository to tileRepo
    }

    @Test
    fun metzR20_doesNotRequestLuxembourg_stillGetsCorridors() = runBlocking {
        val luHits = intArrayOf(0)
        val http = HttpClient(engine(LuMode.ErrorIfHit, luHits, includeThionvilleRadar = false))
        val (repository, _) = repo(http)

        val rings = repository.roadCorridorRingsNear(metzLat, metzLon, radiusKm = 8.0)
        assertTrue(rings.isNotEmpty(), "French Worker corridors must load without LU")
        assertEquals(0, luHits[0], "Metz map radius must not HTTP to geoportail.lu")
        assertNull(repository.lastCorridorFetchError)
        assertNull(repository.lastRadarSourceError)

        repository.clear()
        val zones = repository.zonesNear(metzLat, metzLon, radiusKm = 20.0)
        assertEquals(0, luHits[0], "Metz r=20 must not HTTP to geoportail.lu")
        assertTrue(zones.any { it.id.contains(lufopId) })
        assertTrue(zones.any { it.corridorRings.isNotEmpty() || it.approachPaths.isNotEmpty() })
    }

    @Test
    fun hangingLuxembourgNearBorder_stillYieldsFrenchCorridors() = runBlocking {
        val luHits = intArrayOf(0)
        val http = HttpClient(engine(LuMode.Hang, luHits, includeThionvilleRadar = true))
        val lu = LuxembourgRadarsClient(
            client = http,
            geoJsonUrl = "https://data.geoportail.lu/radar",
            requestTimeoutMs = 200L,
        )
        val (repository, tileRepo) = repo(http, lu = lu)

        // r=20 at Thionville intersects LU — soft-fail must not block Worker tiles.
        val zones = repository.zonesNear(thionvilleLat, thionvilleLon, radiusKm = 20.0)
        assertTrue(luHits[0] >= 1, "Thionville r=20 must attempt LU")
        assertTrue(
            zones.any { it.id.contains(thionvilleLufopId) || it.id.contains(lufopId) },
            "French Lufop radars must remain",
        )
        assertNull(
            repository.lastCorridorFetchError,
            "LU hang must not be attributed as corridor/tile failure, got ${repository.lastCorridorFetchError}",
        )
        assertNotNull(repository.lastRadarSourceError)
        assertTrue(
            repository.lastRadarSourceError!!.contains("geoportail", ignoreCase = true) ||
                repository.lastRadarSourceError!!.contains("timeout", ignoreCase = true),
            "expected LU attribution, got ${repository.lastRadarSourceError}",
        )
        assertTrue(tileRepo.status.value.approachCount >= 1, "Worker tiles must have been fetched")
        assertTrue(
            zones.any { it.corridorRings.isNotEmpty() || it.approachPaths.isNotEmpty() },
            "matched approaches / corridors required",
        )
    }

    @Test
    fun hangingLuxembourg_recalculateCorridorSucceeds() = runBlocking {
        val luHits = intArrayOf(0)
        val http = HttpClient(engine(LuMode.Hang, luHits, includeThionvilleRadar = false))
        val (repository, _) = repo(http)

        assertTrue(repository.roadCorridorRingsNear(metzLat, metzLon, radiusKm = 8.0).isNotEmpty())
        assertEquals(0, luHits[0])
        val result = repository.recalculateCorridorNear(radarLat, radarLon)
        assertTrue(result.matched, "recalculate must match the Maizières radar")
        assertTrue(result.ringCount > 0, "recalculate must restore corridor rings")
        assertNull(repository.lastCorridorFetchError)
    }

    @Test
    fun failingLuxembourgHttp_nearBorder_doesNotMarkCorridorsUnavailable() = runBlocking {
        val luHits = intArrayOf(0)
        val http = HttpClient(engine(LuMode.GatewayTimeout, luHits, includeThionvilleRadar = true))
        var clock = 1_000_000L
        val lu = LuxembourgRadarsClient(
            client = http,
            geoJsonUrl = "https://data.geoportail.lu/radar",
            clockMs = { clock },
            requestTimeoutMs = 1_000L,
        )
        val (repository, _) = repo(http, lu = lu)

        val zones = repository.zonesNear(thionvilleLat, thionvilleLon, radiusKm = 20.0)
        assertEquals(1, luHits[0], "first LU attempt when query intersects LU")
        assertTrue(zones.any { it.corridorRings.isNotEmpty() || it.approachPaths.isNotEmpty() })
        assertNull(repository.lastCorridorFetchError)
        assertNotNull(lu.lastFetchError)

        clock += 5_000L
        repository.clear()
        assertTrue(
            repository.zonesNear(thionvilleLat, thionvilleLon, radiusKm = 20.0)
                .any { it.corridorRings.isNotEmpty() || it.approachPaths.isNotEmpty() },
        )
        assertEquals(1, luHits[0], "backoff must suppress LU retries")
    }

    @Test
    fun aac100kmLuSoftFail_doesNotStickOnLaterMetzMapR20() = runBlocking {
        // AAC alert loop uses 100 km — from Maizières that intersects LU (~27 km).
        // Map / radar debug then re-queries r=20 without needing a refresh; soft-fail
        // text must clear so debug does not claim LU was contacted (GAS-39).
        val luHits = intArrayOf(0)
        val http = HttpClient(engine(LuMode.GatewayTimeout, luHits, includeThionvilleRadar = false))
        val lu = LuxembourgRadarsClient(
            client = http,
            geoJsonUrl = "https://data.geoportail.lu/radar",
            requestTimeoutMs = 1_000L,
        )
        val (repository, _) = repo(http, lu = lu)

        repository.zonesNear(metzLat, metzLon, radiusKm = 100.0)
        assertTrue(luHits[0] >= 1, "AAC 100 km must attempt LU from Maizières")
        assertNotNull(repository.lastRadarSourceError)

        val before = luHits[0]
        repository.zonesNear(metzLat, metzLon, radiusKm = 20.0)
        assertEquals(before, luHits[0], "Metz r=20 must not re-hit geoportail when cache holds")
        assertNull(
            repository.lastRadarSourceError,
            "sticky LU timeout must clear on map-radius query that does not contact LU",
        )
    }
}
