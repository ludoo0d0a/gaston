package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.road.RoadGeometrySource
import fr.geoking.gaston.road.RoadPolyline
import fr.geoking.gaston.shared.location.haversineKm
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Owner regression: Maizières-lès-Metz fr_radar_51555 on D953 must yield a **single**
 * upstream section from backend approaches — never a neighbourhood spider web.
 */
class MaizieresCorridorTest {

    private val csv = """
        Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
        51555;FIXE;01/01/2018 00:00;${MaizieresApproachFixtures.VMA};+${MaizieresApproachFixtures.RADAR_LAT};+${MaizieresApproachFixtures.RADAR_LON}
    """.trimIndent()

    private fun d953ApproachPolyline() = RoadPolyline(
        id = 51555L,
        highwayType = "secondary",
        name = "D953",
        points = MaizieresApproachFixtures.d953Upstream,
        direction = "toward_radar",
        ref = "D953",
        radarId = MaizieresApproachFixtures.RADAR_ID,
        approachBearingDeg = MaizieresApproachFixtures.BEARING_DEG,
    )

    /** Dense residential mesh around the radar (old Overpass "every street" shape). */
    private fun neighbourhoodMesh(): List<RoadPolyline> {
        val mesh = mutableListOf<RoadPolyline>()
        var id = 1L
        for (i in 0..8) {
            val lat0 = MaizieresApproachFixtures.RADAR_LAT - 0.004 + i * 0.001
            mesh += RoadPolyline(
                id = id++,
                highwayType = "residential",
                name = "Rue $i",
                points = listOf(
                    lat0 to (MaizieresApproachFixtures.RADAR_LON - 0.004),
                    lat0 to (MaizieresApproachFixtures.RADAR_LON + 0.004),
                ),
            )
            val lon0 = MaizieresApproachFixtures.RADAR_LON - 0.004 + i * 0.001
            mesh += RoadPolyline(
                id = id++,
                highwayType = "residential",
                name = "Av $i",
                points = listOf(
                    (MaizieresApproachFixtures.RADAR_LAT - 0.004) to lon0,
                    (MaizieresApproachFixtures.RADAR_LAT + 0.004) to lon0,
                ),
            )
        }
        return mesh
    }

    private class CountingSource(private val roads: List<RoadPolyline>) : RoadGeometrySource {
        var fetches = 0
        override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double): List<RoadPolyline> {
            fetches++
            return roads
        }
        override suspend fun fetchRoadsAround(
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
            roadClass: RoadNetworkClass,
        ): List<RoadPolyline> {
            fetches++
            return roads
        }
        override suspend fun clearCache() = Unit
    }

    private fun repository(roads: List<RoadPolyline>): Pair<DangerZoneRepository, CountingSource> {
        val source = CountingSource(roads)
        val engine = MockEngine {
            respond(csv, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/csv"))
        }
        val radars = FranceRadarsClient(HttpClient(engine), csvUrl = "https://radars.test/radars.csv")
        return DangerZoneRepository(
            franceRadarsClient = radars,
            roadGeometryRepository = source,
        ) to source
    }

    @BeforeTest
    fun setUp() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun d953_backendApproach_yieldsSingleUpstreamCorridor() = runBlocking {
        val (repo, source) = repository(listOf(d953ApproachPolyline()))
        val rings = repo.roadCorridorRingsNear(
            MaizieresApproachFixtures.RADAR_LAT,
            MaizieresApproachFixtures.RADAR_LON,
            radiusKm = 5.0,
        )
        assertEquals(1, rings.size, "exactly one corridor for single D953 approach")
        assertFalse(rings.single().synthetic)
        assertTrue(source.fetches >= 1)

        val pathLenKm = MaizieresApproachFixtures.d953Upstream.zipWithNext { a, b ->
            haversineKm(a.first, a.second, b.first, b.second)
        }.sum()
        // Corridor ring should stay near the ~0.8 km D953 section, not span the town.
        assertTrue(pathLenKm < 1.2, "fixture upstream section is a single short road")
        val mid = MaizieresApproachFixtures.d953Upstream[MaizieresApproachFixtures.d953Upstream.size / 2]
        assertTrue(
            DangerZoneTriangle.pointInRing(mid.first, mid.second, rings.single().points),
            "corridor covers D953 mid-section",
        )
        // Far off the road (east into the residential mesh) must stay outside.
        assertFalse(
            DangerZoneTriangle.pointInRing(
                MaizieresApproachFixtures.RADAR_LAT,
                MaizieresApproachFixtures.RADAR_LON + 0.003,
                rings.single().points,
            ),
        )
    }

    @Test
    fun neighbourhoodMeshWithoutTowardRadar_yieldsNoCorridor() = runBlocking {
        val (repo, _) = repository(neighbourhoodMesh())
        val rings = repo.roadCorridorRingsNear(
            MaizieresApproachFixtures.RADAR_LAT,
            MaizieresApproachFixtures.RADAR_LON,
            radiusKm = 5.0,
        )
        assertTrue(
            rings.isEmpty(),
            "raw Overpass-style neighbourhood roads must not invent a corridor",
        )
    }

    @Test
    fun approachPathsBuffer_isSingleSection() {
        val rings = RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(
            MaizieresApproachFixtures.approachPaths(),
        )
        assertEquals(1, rings.size)
        assertEquals(rings.single().first(), rings.single().last())
    }
}
