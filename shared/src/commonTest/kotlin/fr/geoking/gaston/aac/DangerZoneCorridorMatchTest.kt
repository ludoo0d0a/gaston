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
import kotlin.test.assertTrue

/**
 * End-to-end enrich: Lufop/France zone id `fr_dz_*` must attach tile approaches
 * tagged `fr_radar_*` (and tip-near when ids diverge).
 */
class DangerZoneCorridorMatchTest {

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
    fun enrichAttachesApproachWhenRadarIdUsesFrRadarPrefix() = runBlocking {
        var roadFetches = 0
        val engine = MockEngine {
            respond(
                radarCsv,
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/csv"),
            )
        }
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
                        highwayType = "primary",
                        name = null,
                        points = listOf(48.84 to 2.35, 48.85 to 2.35),
                        direction = "toward_radar",
                        radarId = "fr_radar_12014",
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
        val zones = repo.zonesNear(48.85, 2.35, radiusKm = 50.0, corridorEnrichLimit = 6)
        assertTrue(roadFetches >= 1, "R2 approach fetch should run")
        val matched = zones.firstOrNull { it.id == "fr_dz_12014" }
        assertTrue(matched != null, "expected fr_dz_12014 zone from CSV")
        assertTrue(
            matched!!.corridorRings.isNotEmpty(),
            "expected corridor rings after fr_radar↔fr_dz id match (rings=${matched.corridorRings.size})",
        )
    }
}
