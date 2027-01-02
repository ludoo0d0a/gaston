package fr.geoking.gaston.aac

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.FranceRadarsClient
import fr.geoking.gaston.road.RoadGeometryFailureKind
import fr.geoking.gaston.road.RoadGeometrySource
import fr.geoking.gaston.road.RoadGeometryUnavailableException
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * GAS-24 follow-up: paced retry after corridor fetch failure, remember confirmed empty,
 * and keep GAS-32 typed failure causes visible when pending is idle.
 */
class CorridorEnrichRetryAndEmptyTest {

    private val radarCsv = """
        Numéro de radar;Type de radar;Date de mise en service;VMA ;Latitude; Longitude
        12014;FIXE;01/01/2012 00:00;130;+48.8500;+2.3500
    """.trimIndent()

    private class ControllableRoads : RoadGeometrySource {
        var fetchCalls = 0
        var mode: Mode = Mode.Empty
        enum class Mode { Empty, NetworkFail, Approaches }

        override suspend fun fetchRoadsNear(
            latitude: Double,
            longitude: Double,
            radiusKm: Double,
        ): List<RoadPolyline> = fetchAround()

        override suspend fun fetchRoadsAround(
            latitude: Double,
            longitude: Double,
            radiusMeters: Double,
            roadClass: RoadNetworkClass,
        ): List<RoadPolyline> = fetchAround()

        override suspend fun clearCache() = Unit

        private fun fetchAround(): List<RoadPolyline> {
            fetchCalls++
            return when (mode) {
                Mode.Empty -> emptyList()
                Mode.NetworkFail -> throw RoadGeometryUnavailableException(
                    RoadGeometryFailureKind.Network,
                    "connection timeout",
                )
                Mode.Approaches -> listOf(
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
        }
    }

    private fun repo(roads: ControllableRoads): DangerZoneRepository {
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

    @BeforeTest
    fun setUp() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun confirmedEmpty_isNotRefetchedUntilTtl() = runBlocking {
        val roads = ControllableRoads().apply { mode = ControllableRoads.Mode.Empty }
        val repo = repo(roads)
        var clock = 1_000_000L
        repo.nowMs = { clock }

        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(1, roads.fetchCalls)

        // Same area again — empty memory must suppress Worker calls.
        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        repo.roadCorridorRingsNear(48.8501, 2.3501, radiusKm = 8.0)
        assertEquals(1, roads.fetchCalls, "confirmed empty must not re-hit the API every idle tick")

        clock += CorridorEnrichAttemptPolicy.EMPTY_TTL_MS
        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(2, roads.fetchCalls, "after empty TTL a refresh is allowed")
    }

    @Test
    fun failedLoad_retriesAfterFailureSpacingWhileNearby() = runBlocking {
        val roads = ControllableRoads().apply { mode = ControllableRoads.Mode.NetworkFail }
        val repo = repo(roads)
        var clock = 5_000_000L
        repo.nowMs = { clock }

        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(1, roads.fetchCalls)
        assertEquals(RoadGeometryFailureKind.Network, repo.lastCorridorFetchKind)
        assertNotNull(repo.lastCorridorFetchError)

        // Immediate re-entry while nearby must not hammer.
        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(1, roads.fetchCalls)

        clock += CorridorEnrichAttemptPolicy.FAILURE_RETRY_MS
        roads.mode = ControllableRoads.Mode.Approaches
        val rings = repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(2, roads.fetchCalls, "after failure spacing, retry while still nearby")
        assertTrue(rings.isNotEmpty(), "retry must be able to attach a real road corridor")
        assertNull(repo.lastCorridorFetchError, "successful enrich clears the typed failure")
    }

    @Test
    fun gas32_typedFailureSurvivesIdlePendingEmpty() = runBlocking {
        val roads = ControllableRoads().apply { mode = ControllableRoads.Mode.NetworkFail }
        val repo = repo(roads)
        var clock = 9_000_000L
        repo.nowMs = { clock }

        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(RoadGeometryFailureKind.Network, repo.lastCorridorFetchKind)

        // Still inside failure spacing → pending empty → must NOT wipe GAS-32 cause
        // while the nearby radar is still affected.
        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(1, roads.fetchCalls)
        assertEquals(RoadGeometryFailureKind.Network, repo.lastCorridorFetchKind)
        assertTrue(repo.lastCorridorFetchError!!.contains("timeout"))
    }

    @Test
    fun failedLoad_errorClearsWhenNoNearbyRadarAffected() = runBlocking {
        val roads = ControllableRoads().apply { mode = ControllableRoads.Mode.NetworkFail }
        val repo = repo(roads)
        var clock = 13_000_000L
        repo.nowMs = { clock }

        repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(RoadGeometryFailureKind.Network, repo.lastCorridorFetchKind)
        assertNotNull(repo.lastCorridorFetchError)

        // Far from the failed radar — no nearby zone still waiting on that failure.
        repo.roadCorridorRingsNear(45.7500, 4.8500, radiusKm = 8.0)
        assertNull(repo.lastCorridorFetchError, "stale failure must clear when nothing nearby is affected")
        assertNull(repo.lastCorridorFetchKind)
    }

    @Test
    fun permanentUnconfigured_staysVisibleWhileNearbyRadarAffected() = runBlocking {
        val unconfigured = object : RoadGeometrySource {
            var calls = 0
            override suspend fun fetchRoadsNear(
                latitude: Double,
                longitude: Double,
                radiusKm: Double,
            ): List<RoadPolyline> = fetch()

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ): List<RoadPolyline> = fetch()

            override suspend fun clearCache() = Unit

            private fun fetch(): List<RoadPolyline> {
                calls++
                throw RoadGeometryUnavailableException(
                    RoadGeometryFailureKind.Unconfigured,
                    "tiles_api_unconfigured",
                )
            }
        }
        val engine = MockEngine {
            respond(
                radarCsv,
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/csv"),
            )
        }
        val permanentRepo = DangerZoneRepository(
            franceRadarsClient = FranceRadarsClient(
                HttpClient(engine),
                csvUrl = "https://radars.test/radars.csv",
            ),
            roadGeometryRepository = unconfigured,
        )
        var clock = 15_000_000L
        permanentRepo.nowMs = { clock }

        permanentRepo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(RoadGeometryFailureKind.Unconfigured, permanentRepo.lastCorridorFetchKind)
        assertTrue(permanentRepo.lastCorridorFetchError!!.contains("unconfigured"))

        // Idle pending while still nearby — permanent cause must remain visible.
        permanentRepo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertEquals(1, unconfigured.calls)
        assertEquals(RoadGeometryFailureKind.Unconfigured, permanentRepo.lastCorridorFetchKind)

        // Leave the area — even permanent causes clear when no radar is affected.
        permanentRepo.roadCorridorRingsNear(45.7500, 4.8500, radiusKm = 8.0)
        assertNull(permanentRepo.lastCorridorFetchError)
        assertNull(permanentRepo.lastCorridorFetchKind)
    }

    @Test
    fun panKeepsCorridor_andFailedNewEnrichKeepsTypedError() = runBlocking {
        val roads = ControllableRoads().apply { mode = ControllableRoads.Mode.Approaches }
        val repo = repo(roads)
        var clock = 11_000_000L
        repo.nowMs = { clock }

        val first = repo.roadCorridorRingsNear(48.8500, 2.3500, radiusKm = 8.0)
        assertTrue(first.isNotEmpty())

        // Force a later enrich attempt for the same zone by clearing corridors via recalculate
        // then failing — exercises failure memory without wiping the typed kind.
        roads.mode = ControllableRoads.Mode.NetworkFail
        repo.recalculateCorridorNear(48.8500, 2.3500)
        assertEquals(RoadGeometryFailureKind.Network, repo.lastCorridorFetchKind)
    }
}
