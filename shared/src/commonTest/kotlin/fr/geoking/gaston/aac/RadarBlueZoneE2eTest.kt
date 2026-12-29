package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.overpass.OverpassClient
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.road.RoadGeometrySource
import fr.geoking.gaston.road.RoadPolyline
import fr.geoking.gaston.shared.network.RateLimitTracker
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * End-to-end style checks of the radar → precomputed approach → blue corridor pipeline.
 *
 * Corridors come from tile / `/v1/radar-roads` approaches (`toward_radar`), not from
 * client-side Overpass "follow all connected ways" walks.
 *
 * Scenario: a fixed radar (130 km/h) sits on a north–south motorway at 48.8500 / 2.3500.
 */
class RadarBlueZoneE2eTest {

    private val radarHost = "radars.test"
    private val overpassHost = "overpass-api.de"

    private val radarCsv = """
        Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
        12014;FIXE;01/01/2012 00:00;130;+48.8500;+2.3500
    """.trimIndent()

    /** Motorway running south → north through the radar, 48.8300 → 48.8700 (~4.4 km). */
    private val motorwayLatitudes = (0..8).map { 48.8300 + it * 0.0050 }

    private fun approachPolylines(radarId: String = "fr_radar_12014"): List<RoadPolyline> {
        val south = motorwayLatitudes.filter { it <= 48.8500 }.map { it to 2.35 }
        val north = motorwayLatitudes.filter { it >= 48.8500 }.reversed().map { it to 2.35 }
        return listOf(
            RoadPolyline(
                id = 101L,
                highwayType = "motorway",
                name = "A1",
                points = south,
                direction = "toward_radar",
                radarId = radarId,
                approachBearingDeg = 0.0,
            ),
            RoadPolyline(
                id = 102L,
                highwayType = "motorway",
                name = "A1",
                points = north,
                direction = "toward_radar",
                radarId = radarId,
                approachBearingDeg = 180.0,
            ),
        )
    }

    private inner class FakeRoadSource(
        private val roads: () -> List<RoadPolyline> = { approachPolylines() },
    ) : RoadGeometrySource {
        var fetchCalls = 0
        override suspend fun fetchRoadsNear(
            latitude: Double,
            longitude: Double,
            radiusKm: Double,
        ): List<RoadPolyline> {
            fetchCalls++
            return roads()
        }

        override suspend fun fetchRoadsAround(
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
            roadClass: RoadNetworkClass,
        ): List<RoadPolyline> {
            fetchCalls++
            return roads()
        }

        override suspend fun clearCache() = Unit
    }

    /** Counts radar CSV + optional Overpass (spacing tests only). */
    private inner class FakeNetwork(
        private val csv: String = radarCsv,
        private val roads: () -> List<RoadPolyline> = { approachPolylines() },
    ) {
        var overpassCalls = 0
        var radarCalls = 0
        val roadSource = FakeRoadSource(roads)

        val engine = MockEngine { request ->
            if (request.url.host == radarHost) {
                radarCalls++
                respond(csv, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/csv"))
            } else {
                overpassCalls++
                respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }

        val overpass = OverpassClient(
            HttpClient(engine),
            baseUrl = "https://$overpassHost/api/interpreter",
            interpreterUrls = listOf("https://$overpassHost/api/interpreter"),
            minIntervalMs = 0L,
        )
        val radars = FranceRadarsClient(HttpClient(engine), csvUrl = "https://$radarHost/radars.csv")
        val repository = DangerZoneRepository(
            franceRadarsClient = radars,
            roadGeometryRepository = roadSource,
        )
    }

    @BeforeTest
    fun setUp() {
        RateLimitTracker.reset()
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    private fun blue(rings: List<RadarCorridorOverlay>, lat: Double, lon: Double) =
        rings.any { DangerZoneTriangle.pointInRing(lat, lon, it.points) }

    private fun bluePoints(rings: List<List<Pair<Double, Double>>>, lat: Double, lon: Double) =
        rings.any { DangerZoneTriangle.pointInRing(lat, lon, it) }

    @Test
    fun radarZone_getsBlueCorridorAlongTheRoad_fromPrecomputedApproaches() = runBlocking {
        val net = FakeNetwork()

        val rings = net.repository.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)

        assertTrue(rings.isNotEmpty(), "a blue corridor must be produced for the radar")
        assertTrue(rings.none { it.synthetic }, "approach corridors must not be marked synthetic")
        assertTrue(blue(rings, 48.8473, 2.3500), "corridor should cover the road south of the radar")
        assertTrue(blue(rings, 48.8527, 2.3500), "corridor should cover the road north of the radar")
        assertFalse(blue(rings, 48.8500, 2.3520), "corridor must not spill far off the road")
        assertEquals(1, net.roadSource.fetchCalls, "one road query per road-class batch")
        assertEquals(0, net.overpassCalls, "corridor enrichment must not hit Overpass")
        assertEquals(1, net.radarCalls, "radar CSV fetched once")
    }

    @Test
    fun twoRadarsSameClass_shareOneApproachFetch() = runBlocking {
        val net = FakeNetwork(
            csv = """
                Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
                12014;FIXE;01/01/2012 00:00;130;+48.8500;+2.3500
                12015;FIXE;01/01/2012 00:00;130;+48.8600;+2.3500
            """.trimIndent(),
            roads = {
                approachPolylines("fr_radar_12014") + approachPolylines("fr_radar_12015").map {
                    it.copy(id = it.id + 1000)
                }
            },
        )

        val rings = net.repository.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertTrue(rings.isNotEmpty())
        assertEquals(1, net.roadSource.fetchCalls, "same class → one approach fetch for both radars")
    }

    @Test
    fun corridor_isUpstreamOnly_whenCameraMonitorsNorthbound() {
        val road = RoadPolyline(
            id = 101L,
            highwayType = "motorway",
            name = "A1",
            points = motorwayLatitudes.map { it to 2.35 },
        )
        val rings = RadarRoadCorridorCalculator.corridorRings(
            tipLat = 48.8500,
            tipLon = 2.3500,
            radiusMeters = 800.0,
            monitoredBearingDegrees = 0.0,
            bidirectional = false,
            roads = listOf(road),
        )
        assertTrue(rings.isNotEmpty())
        assertTrue(bluePoints(rings, 48.8473, 2.3500), "upstream (south) must be blue")
        assertFalse(bluePoints(rings, 48.8527, 2.3500), "downstream (north) must not be blue")
    }

    @Test
    fun repeatedMapRefresh_doesNotRefetchApproaches_forAZoneAlreadyEnriched() = runBlocking {
        val net = FakeNetwork()

        net.repository.roadCorridorRingsNear(48.8500, 2.3500)
        net.repository.roadCorridorRingsNear(48.8500, 2.3500)
        net.repository.roadCorridorRingsNear(48.8502, 2.3501)

        assertEquals(1, net.roadSource.fetchCalls, "enriched zones must not trigger new approach fetches")
    }

    @Test
    fun panBeyondCacheHysteresis_keepsExistingCorridorWithoutBlink() = runBlocking {
        // GAS-24: moving > 0.4 * radiusKm used to replace cachedZones and clear corridorAttemptedIds,
        // wiping blue corridors until a slow re-enrich. Merge must keep rings for the same radar.
        val net = FakeNetwork()
        val first = net.repository.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertTrue(first.isNotEmpty())
        assertEquals(1, net.roadSource.fetchCalls)

        // ~4 km north → exceeds 8km * 0.4 = 3.2 km hysteresis → needRefresh.
        val afterPan = net.repository.roadCorridorRingsNear(48.8860, 2.3500, radiusKm = 8.0)
        assertTrue(afterPan.isNotEmpty(), "corridor must survive pan refresh for in-range radar")
        assertTrue(blue(afterPan, 48.8473, 2.3500), "preserved corridor geometry must still cover the road")
        assertEquals(
            1,
            net.roadSource.fetchCalls,
            "preserved enrichment must not re-fetch approaches on pan refresh",
        )
    }


    @Test
    fun recalculateCorridorNear_clearsAndRebuildsBlueZone() = runBlocking {
        val net = FakeNetwork()
        val first = net.repository.roadCorridorRingsNear(48.8500, 2.3500)
        assertTrue(first.isNotEmpty())
        assertEquals(1, net.roadSource.fetchCalls)

        val result = net.repository.recalculateCorridorNear(48.8500, 2.3500)
        assertTrue(result.matched)
        assertTrue(result.ringCount > 0)
        assertFalse(result.synthetic)
        assertEquals(2, net.roadSource.fetchCalls, "recalculate must fetch approaches again after cache clear")

        val again = net.repository.roadCorridorRingsNear(48.8500, 2.3500)
        assertTrue(blue(again, 48.8473, 2.3500))
    }

    @Test
    fun emptyApproaches_yieldNoCorridor_withoutLocalCompute() = runBlocking {
        val net = FakeNetwork(roads = { emptyList() })

        val rings = net.repository.roadCorridorRingsNear(48.8500, 2.3500)
        assertTrue(rings.isEmpty(), "no backend approaches → no corridor (no synthetic / Overpass)")
        assertEquals(0, net.overpassCalls)
    }

    @Test
    fun rawOverpassNeighbourhoodRoads_doNotBecomeCorridorWithoutTowardRadar() = runBlocking {
        val neighbourhood = listOf(
            RoadPolyline(1L, "residential", "Rue A", listOf(48.849 to 2.349, 48.851 to 2.349)),
            RoadPolyline(2L, "residential", "Rue B", listOf(48.849 to 2.351, 48.851 to 2.351)),
            RoadPolyline(3L, "tertiary", "D953", listOf(48.848 to 2.350, 48.852 to 2.350)),
            RoadPolyline(4L, "service", "Parking", listOf(48.850 to 2.348, 48.850 to 2.352)),
        )
        val net = FakeNetwork(roads = { neighbourhood })

        val rings = net.repository.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertTrue(rings.isEmpty(), "no toward_radar → no corridor (API-only policy)")
        assertEquals(0, net.overpassCalls)
    }

    @Test
    fun radarOff_returnsNoZonesAndDoesNotFetchApproaches() = runBlocking {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, false)
        val net = FakeNetwork()

        val rings = net.repository.roadCorridorRingsNear(48.8500, 2.3500)
        assertTrue(rings.isEmpty())
        assertEquals(0, net.roadSource.fetchCalls)
        assertEquals(0, net.radarCalls)
    }

    @Test
    fun overpassClient_spacesConsecutiveQueries_byMinInterval() = runBlocking {
        val net = FakeNetwork()
        val spaced = OverpassClient(HttpClient(net.engine), minIntervalMs = 250L)

        val start = TimeSource.Monotonic.markNow()
        repeat(3) { spaced.queryRoadWaysAround(48.85, 2.35, radiusMeters = 100, highwayRegex = "motorway") }
        val elapsedMs = start.elapsedNow().inWholeMilliseconds

        assertEquals(3, net.overpassCalls)
        assertTrue(elapsedMs >= 500L, "3 queries with 250 ms spacing must take >= 500 ms, took $elapsedMs ms")
    }

    @Test
    fun radarCsv_isFetchedOnce_andServedFromMemoryWithin24h() = runBlocking {
        val net = FakeNetwork()

        net.radars.getRecordsNear(48.85, 2.35, radiusKm = 10.0)
        net.radars.getRecordsNear(48.85, 2.35, radiusKm = 10.0)

        assertEquals(1, net.radarCalls, "radar CSV must be cached (24 h TTL) between calls")
    }
}
