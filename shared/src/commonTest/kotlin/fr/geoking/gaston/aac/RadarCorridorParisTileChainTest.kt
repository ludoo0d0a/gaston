package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.FranceRadarRecord
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.api.radars.GastonRadarTilesApiClient
import fr.geoking.gaston.geo.Geohash
import fr.geoking.gaston.road.InMemoryRadarTileStore
import fr.geoking.gaston.road.RadarTileRepository
import fr.geoking.gaston.road.RoadGeometryUnavailableException
import fr.geoking.gaston.road.TileRoadGeometrySource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Full chain for a Paris-scale Zone de danger view (~2 km scale bar):
 * Worker tile HTTP → approaches → Lufop-style pin association → corridor rings.
 *
 * Camera at NE Paris (screenshot area); no further gesture required after open.
 */
class RadarCorridorParisTileChainTest {

    // NE Paris / Saint-Denis fringe — same ballpark as the phone screenshot.
    private val cameraLat = 48.8920
    private val cameraLon = 2.3650
    private val radarLat = 48.8915
    private val radarLon = 2.3645

    @BeforeTest
    fun setUp() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun blankKey_tileSourceThrowsUnconfigured_notSilentEmpty() = runBlocking {
        val api = GastonRadarTilesApiClient(HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }), "", "")
        val source = TileRoadGeometrySource(RadarTileRepository(api, InMemoryRadarTileStore()))
        val err = assertFailsWith<RoadGeometryUnavailableException> {
            source.fetchRoadsAround(cameraLat, cameraLon, 3_000.0, RoadNetworkClass.Urban)
        }
        assertTrue(err.message!!.contains("tiles_api_unconfigured"))
    }

    @Test
    fun http401_doesNotMarkZoneAttempted_soRetryCanSucceed() = runBlocking {
        var authOk = false
        val cell = Geohash.encode(radarLat, radarLon, 5)
        val tileJson = parisTileJson(cell)
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/v1/tiles/manifest") -> {
                    if (!authOk) {
                        respond(
                            """{"error":"unauthorized"}""",
                            HttpStatusCode.Unauthorized,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    } else {
                        respond(
                            """{"scheme":"geohash","version":"paris-v1","tiles":[{"cell":"$cell","precision":5,"radar_count":1}]}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                }
                path.contains("/v1/tiles/") -> {
                    if (!authOk) {
                        respond("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized)
                    } else {
                        respond(tileJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
                else -> respond(radarCsv(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/csv"))
            }
        }
        val http = HttpClient(engine)
        val tiles = GastonRadarTilesApiClient(http, "https://gaston-api.test", "valid-key")
        val source = TileRoadGeometrySource(RadarTileRepository(tiles, InMemoryRadarTileStore()))
        val repo = DangerZoneRepository(
            franceRadarsClient = FranceRadarsClient(http, csvUrl = "https://radars.test/radars.csv"),
            roadGeometryRepository = source,
        )
        // #448 paces failed enrich retries; advance the clock instead of waiting wall time.
        var clock = 1_000_000L
        repo.nowMs = { clock }

        val first = repo.roadCorridorRingsNear(cameraLat, cameraLon, radiusKm = 8.0)
        assertTrue(first.isEmpty(), "401 must yield no corridors")
        assertTrue(
            repo.lastCorridorFetchError?.contains("401") == true ||
                repo.lastCorridorFetchError?.contains("unauthorized", ignoreCase = true) == true,
            "expected 401 detail, got ${repo.lastCorridorFetchError}",
        )

        authOk = true
        val blocked = repo.roadCorridorRingsNear(cameraLat, cameraLon, radiusKm = 8.0)
        assertTrue(blocked.isEmpty(), "retry before FAILURE_RETRY_MS must stay empty")
        assertTrue(
            repo.lastCorridorFetchError?.contains("401") == true ||
                repo.lastCorridorFetchError?.contains("unauthorized", ignoreCase = true) == true,
            "401 detail must remain while nearby radar is still in the failure window",
        )

        clock += CorridorEnrichAttemptPolicy.FAILURE_RETRY_MS
        val second = repo.roadCorridorRingsNear(cameraLat, cameraLon, radiusKm = 8.0)
        assertTrue(second.isNotEmpty(), "after auth recovers, corridors must appear (attempt not sticky)")
        assertTrue(second.none { it.synthetic })
        assertTrue(
            second.any { DangerZoneTriangle.pointInRing(radarLat - 0.002, radarLon, it.points) },
            "corridor must follow the approach road south of the camera",
        )
    }

    @Test
    fun validKey_parisTile_associatesLufopStylePin_andProducesRings() = runBlocking {
        val cell = Geohash.encode(radarLat, radarLon, 5)
        val tileJson = parisTileJson(cell)
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/v1/tiles/manifest") -> respond(
                    """{"scheme":"geohash","version":"paris-v1","tiles":[{"cell":"$cell","precision":5,"radar_count":1}]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                path.contains("/v1/tiles/") -> respond(
                    tileJson,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond(radarCsv(), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/csv"))
            }
        }
        val http = HttpClient(engine)
        val tiles = GastonRadarTilesApiClient(http, "https://gaston-api.test", "valid-key")
        assertTrue(tiles.isConfigured)
        val tileRepo = RadarTileRepository(tiles, InMemoryRadarTileStore())
        val source = TileRoadGeometrySource(tileRepo)
        val repo = DangerZoneRepository(
            franceRadarsClient = FranceRadarsClient(http, csvUrl = "https://radars.test/radars.csv"),
            roadGeometryRepository = source,
        )

        // Simulate open map at ~2 km scale: one corridor request, no further gesture.
        val rings = repo.roadCorridorRingsNear(cameraLat, cameraLon, radiusKm = 8.0)
        assertTrue(rings.isNotEmpty(), "expected corridor rings from Paris tile approaches")
        assertEquals(null, repo.lastCorridorFetchError)
        assertTrue(tileRepo.status.value.approachCount >= 1)
        assertTrue(rings.none { it.synthetic }, "must not invent synthetic wedges")

        // Half-width 35 m → ~70 m ribbon. At 2 km scale (~10 km map width / ~1080 px) ≈ 7–8 px —
        // visible as a thin blue strip; report width separately, do not widen here.
        val halfWidth = RadarRoadCorridorCalculator.ROAD_CORRIDOR_HALF_WIDTH_METERS
        assertEquals(35.0, halfWidth)
    }

    @Test
    fun tipProximityMatchesOscRadarPinToFrRadarApproach() {
        // Lufop id vs tile radar_id: normalize + tip near zone (250 m).
        val zone = DangerZone(
            id = "osc_radar_99001",
            centerLatitude = radarLat,
            centerLongitude = radarLon,
            radiusMeters = 400.0,
            speedLimitKmH = 50,
            kind = DangerZoneKind.SpeedControlArea,
            source = "lufop",
            roadClass = RoadNetworkClass.Urban,
        )
        val approach = fr.geoking.gaston.road.RoadPolyline(
            id = 1L,
            highwayType = "primary",
            name = "N2",
            points = listOf(
                (radarLat - 0.004) to radarLon,
                radarLat to radarLon,
            ),
            direction = "toward_radar",
            radarId = "fr_radar_99001",
            approachBearingDeg = 0.0,
        )
        assertTrue(RadarApproachMatching.matchesZone(approach, zone))
    }

    private fun radarCsv(): String = """
        Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
        99001;FIXE;01/01/2018 00:00;50;+$radarLat;+$radarLon
    """.trimIndent()

    private fun parisTileJson(cell: String): String {
        // GeoJSON order [lon, lat]; approach ends at the radar tip.
        val tipLon = radarLon
        val tipLat = radarLat
        val southLat = radarLat - 0.004
        return """
            {
              "cell":"$cell",
              "dataset_version":"paris-v1",
              "radars":[{"id":"fr_radar_99001","lat":$radarLat,"lon":$radarLon,"vma":50,"type":"FIXE"}],
              "approaches":[{
                "id":"a-paris-99001",
                "radar_id":"fr_radar_99001",
                "provider":"osm",
                "provider_feature_id":"w/1",
                "road_class":"primary",
                "direction":"toward_radar",
                "approach_bearing_deg":0.0,
                "coordinates":[[$tipLon,$southLat],[$tipLon,$tipLat]]
              }]
            }
        """.trimIndent()
    }
}
