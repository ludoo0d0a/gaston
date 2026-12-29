package fr.geoking.gaston.road

import fr.geoking.gaston.aac.RoadNetworkClass
import fr.geoking.gaston.api.radars.GastonRadarRoadsApiClient
import fr.geoking.gaston.api.radars.GastonRadarTilesApiClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RoadGeometryFailurePropagationTest {

    @Test
    fun tilesClient_malformedKey_returnsTypedErrorWithoutSending() = runBlocking {
        var sent = false
        val http = HttpClient(MockEngine {
            sent = true
            respond("{}", HttpStatusCode.OK)
        })
        val api = GastonRadarTilesApiClient(http, "https://gaston-api.test", "bad key with spaces")
        val result = api.fetchManifest()
        assertTrue(result is fr.geoking.gaston.api.radars.TileManifestFetch.Error)
        val err = result as fr.geoking.gaston.api.radars.TileManifestFetch.Error
        assertEquals(RoadGeometryFailureKind.MalformedKey, err.kind)
        assertFalseSent(sent)
    }

    @Test
    fun tilesClient_http401_mapsUnauthorizedKind() = runBlocking {
        val http = HttpClient(MockEngine {
            respond(
                """{"error":"unauthorized"}""",
                HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        val api = GastonRadarTilesApiClient(http, "https://gaston-api.test", "valid-key")
        val result = api.fetchManifest()
        assertTrue(result is fr.geoking.gaston.api.radars.TileManifestFetch.Error)
        assertEquals(
            RoadGeometryFailureKind.Unauthorized,
            (result as fr.geoking.gaston.api.radars.TileManifestFetch.Error).kind,
        )
    }

    @Test
    fun roadsClient_http401_throwsUnauthorizedNotNull() = runBlocking {
        val http = HttpClient(MockEngine {
            respond("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized)
        })
        val api = GastonRadarRoadsApiClient(http, "https://gaston-api.test", "valid-key")
        val err = assertFailsWith<RoadGeometryUnavailableException> {
            api.fetchRadarRoads(48.0, 2.0, 5.0)
        }
        assertEquals(RoadGeometryFailureKind.Unauthorized, err.kind)
    }

    @Test
    fun roadsClient_malformedKey_throwsWithoutSending() = runBlocking {
        var sent = false
        val http = HttpClient(MockEngine {
            sent = true
            respond("{}", HttpStatusCode.OK)
        })
        val api = GastonRadarRoadsApiClient(http, "https://gaston-api.test", "key\nwith\nnewlines")
        val err = assertFailsWith<RoadGeometryUnavailableException> {
            api.fetchRadarRoads(48.0, 2.0, 5.0)
        }
        assertEquals(RoadGeometryFailureKind.MalformedKey, err.kind)
        assertFalseSent(sent)
    }

    @Test
    fun composite_rethrowsPermanentPrimaryFailure_withoutCallingFallback() = runBlocking {
        var fallbackCalls = 0
        val primary = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double) =
                throw RoadGeometryUnavailableException(
                    RoadGeometryFailureKind.Unauthorized,
                    "manifest: HTTP 401: unauthorized",
                )

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ) = fetchRoadsNear(latitude, longitude, radiusMeters / 1000.0)

            override suspend fun clearCache() {}
        }
        val fallback = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double): List<RoadPolyline> {
                fallbackCalls++
                return emptyList()
            }

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ): List<RoadPolyline> {
                fallbackCalls++
                return emptyList()
            }

            override suspend fun clearCache() {}
        }
        val composite = CompositeRoadGeometrySource(primary, fallback)
        val err = assertFailsWith<RoadGeometryUnavailableException> {
            composite.fetchRoadsNear(48.0, 2.0, 1.0)
        }
        assertEquals(RoadGeometryFailureKind.Unauthorized, err.kind)
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun composite_fallsThroughOnEmptyPrimary_toFallback() = runBlocking {
        val primary = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double) =
                emptyList<RoadPolyline>()

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ) = emptyList<RoadPolyline>()

            override suspend fun clearCache() {}
        }
        val fallback = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double) =
                listOf(RoadPolyline(1, "primary", "A", listOf(1.0 to 2.0, 1.1 to 2.1)))

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ) = fetchRoadsNear(latitude, longitude, radiusMeters / 1000.0)

            override suspend fun clearCache() {}
        }
        val roads = CompositeRoadGeometrySource(primary, fallback).fetchRoadsNear(48.0, 2.0, 1.0)
        assertEquals("A", roads.first().name)
    }

    @Test
    fun composite_fallsThroughOnTransientPrimary_toFallback() = runBlocking {
        var fallbackCalls = 0
        val primary = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double) =
                throw RoadGeometryUnavailableException(
                    RoadGeometryFailureKind.Network,
                    "manifest: network_error",
                )

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ) = fetchRoadsNear(latitude, longitude, radiusMeters / 1000.0)

            override suspend fun clearCache() {}
        }
        val fallback = object : RoadGeometrySource {
            override suspend fun fetchRoadsNear(latitude: Double, longitude: Double, radiusKm: Double): List<RoadPolyline> {
                fallbackCalls++
                return listOf(RoadPolyline(2, "motorway", "B", listOf(3.0 to 4.0, 3.1 to 4.1)))
            }

            override suspend fun fetchRoadsAround(
                latitude: Double,
                longitude: Double,
                radiusMeters: Double,
                roadClass: RoadNetworkClass,
            ) = fetchRoadsNear(latitude, longitude, radiusMeters / 1000.0)

            override suspend fun clearCache() {}
        }
        val roads = CompositeRoadGeometrySource(primary, fallback).fetchRoadsNear(48.0, 2.0, 1.0)
        assertEquals("B", roads.first().name)
        assertEquals(1, fallbackCalls)
    }

    private fun assertFalseSent(sent: Boolean) {
        assertTrue(!sent, "HTTP must not be sent for malformed key")
    }
}
