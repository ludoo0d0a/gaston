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
 * Radar alert path must not fire residual Overpass queries.
 * Pins come from primary feeds; corridors from R2 / radar-roads.
 */
class DangerZoneRepositoryNoOverpassTest {

    private val radarCsv = """
        Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
        12014;FIXE;01/01/2012 00:00;130;+48.8500;+2.3500
    """.trimIndent()

    @BeforeTest
    fun setUp() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun zonesNear_loadsPrimaryRadarsAndR2Approaches_withoutOverpass() = runBlocking {
        var httpCalls = 0
        val engine = MockEngine { request ->
            httpCalls++
            // Only the France radars CSV host should be hit — never an Overpass interpreter.
            assertTrue(
                !request.url.host.contains("overpass", ignoreCase = true),
                "unexpected Overpass host: ${request.url}",
            )
            respond(
                radarCsv,
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/csv"),
            )
        }
        var roadFetches = 0
        val roads = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(
                latitude: Double,
                longitude: Double,
                radiusKm: Double,
            ): List<RoadPolyline> = emptyList()

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ): List<RoadPolyline> {
                roadFetches++
                return listOf(
                    RoadPolyline(
                        id = 1L,
                        highwayType = "motorway",
                        name = "A1",
                        points = listOf(48.84 to 2.35, 48.85 to 2.35),
                        direction = "toward_radar",
                        radarId = "fr_dz_12014",
                        approachBearingDeg = 0.0,
                    ),
                )
            }

            override suspend fun clearCache() = Unit
        }

        val repo = DangerZoneRepository(
            franceRadarsClient = FranceRadarsClient(
                HttpClient(engine),
                csvUrl = "https://radars.test/radars.csv",
            ),
            roadGeometryRepository = roads,
        )
        val zones = repo.zonesNear(48.85, 2.35, radiusKm = 50.0)
        assertTrue(zones.any { it.id.contains("12014") })
        assertTrue(httpCalls >= 1)
        assertTrue(roadFetches >= 1, "R2 approach path should run")
        // Structural: DangerZoneRepository no longer accepts OverpassClient / OsmRoadClassifier /
        // RadarOsmEnricher — residual Overpass classify / enrich / 100 km bbox paths are gone.
    }

    @Test
    fun zonesNear_emptyFeeds_doesNotInventOsmOverpassCameras() = runBlocking {
        val engine = MockEngine {
            respond(
                """
                Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
                """.trimIndent(),
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/csv"),
            )
        }
        val repo = DangerZoneRepository(
            franceRadarsClient = FranceRadarsClient(
                HttpClient(engine),
                csvUrl = "https://radars.test/empty.csv",
            ),
        )
        val zones = repo.zonesNear(48.85, 2.35, radiusKm = 100.0)
        assertEquals(0, zones.count { it.id.startsWith("osm_") })
    }
}
