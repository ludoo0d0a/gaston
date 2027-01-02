package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.road.RoadGeometrySource
import fr.geoking.gaston.road.RoadPolyline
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
import kotlin.test.assertTrue

/**
 * GAS-39 regression: zoomed-out phone map must attach corridors to urban radars that sit
 * inside the map query radius but outside `radiusMeters + 3 km` (the AAC prefetch).
 *
 * Scenario mirrors Maizières overview — VMA 50 (~urban 300 m) about 5 km from camera.
 */
class CorridorMapEnrichRadiusTest {

    private val centerLat = 49.212
    private val centerLon = 6.160
    /** ~5.0 km north of camera (1° lat ≈ 111 km). */
    private val radarLat = centerLat + 5.0 / 111.0
    private val radarLon = centerLon

    private val radarCsv = """
        Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
        51550;FIXE;01/01/2018 00:00;50;+$radarLat;+$radarLon
    """.trimIndent()

    private class RecordingRoads(
        private val tipLat: Double,
        private val tipLon: Double,
    ) : RoadGeometrySource {
        var fetchCalls = 0
        var lastRadiusMeters = 0.0

        override suspend fun fetchRoadsNear(
            latitude: Double,
            longitude: Double,
            radiusKm: Double,
        ): List<RoadPolyline> {
            fetchCalls++
            lastRadiusMeters = radiusKm * 1000.0
            return approaches()
        }

        override suspend fun fetchRoadsAround(
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
            roadClass: RoadNetworkClass,
        ): List<RoadPolyline> {
            fetchCalls++
            lastRadiusMeters = radiusMeters
            return approaches()
        }

        override suspend fun clearCache() = Unit

        private fun approaches(): List<RoadPolyline> = listOf(
            RoadPolyline(
                id = 1L,
                highwayType = "primary",
                name = "D953",
                points = listOf(
                    (tipLat - 0.002) to tipLon,
                    tipLat to tipLon,
                ),
                direction = "toward_radar",
                radarId = "fr_radar_51550",
                approachBearingDeg = 0.0,
            ),
        )
    }

    @BeforeTest
    fun setUp() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    private fun repo(roads: RecordingRoads): DangerZoneRepository {
        val engine = MockEngine {
            respond(
                radarCsv,
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/csv"),
            )
        }
        return DangerZoneRepository(
            franceRadarsClient = FranceRadarsClient(
                HttpClient(engine),
                csvUrl = "https://radars.test/radars.csv",
            ),
            roadGeometryRepository = roads,
        )
    }

    @Test
    fun mapQuery_enrichesUrbanRadarBeyondAacPrefetch() = runBlocking {
        val roads = RecordingRoads(radarLat, radarLon)
        val repo = repo(roads)

        // Sanity: AAC-style max for urban is 3.3 km — radar at 5 km would be skipped.
        val aacMax = CorridorEnrichEligibility.maxDistanceMeters(
            zoneRadiusMeters = DangerZoneDistances.URBAN_METERS,
            mapQueryRadiusMeters = null,
        )
        assertTrue(5_000.0 > aacMax, "fixture must sit beyond AAC prefetch")

        val rings = repo.roadCorridorRingsNear(centerLat, centerLon, radiusKm = 12.0)
        assertEquals(1, roads.fetchCalls, "map path must fetch approaches for the viewport")
        assertTrue(
            roads.lastRadiusMeters >= 12_000.0 - 1.0,
            "Worker fetch must cover the map query circle, got ${roads.lastRadiusMeters}",
        )
        assertTrue(rings.isNotEmpty(), "urban radar at ~5 km must get a corridor on the map path")
    }

    @Test
    fun aacZonesNear_stillUsesTightPrefetch() = runBlocking {
        val roads = RecordingRoads(radarLat, radarLon)
        val repo = repo(roads)

        // 100 km collect (alert loop) with default AAC enrich — 5 km urban stays outside pad.
        repo.zonesNear(centerLat, centerLon, radiusKm = 100.0)
        assertEquals(
            0,
            roads.fetchCalls,
            "AAC path must not enrich an urban radar beyond radiusMeters+3km",
        )
    }
}
