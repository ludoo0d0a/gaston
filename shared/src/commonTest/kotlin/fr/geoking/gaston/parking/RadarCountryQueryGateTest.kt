package fr.geoking.gaston.parking

import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.api.radars.LuxembourgRadarsClient
import fr.geoking.gaston.api.radars.LuxembourgRadarsProvider
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiSearchRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * GAS-36 follow-up: national radar sources only when the query circle intersects
 * that country — Metz must not contact Luxembourg; Thionville r=20 may.
 */
class RadarCountryQueryGateTest {

    @BeforeTest
    fun enableRadar() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun clearFlags() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun metzMaizieres_r20_doesNotIntersectLuxembourg() {
        assertFalse(
            ParkingRegion.Luxembourg.intersectsQueryCircle(49.20944, 6.14553, radiusKm = 20.0),
            "Maizières-lès-Metz r=20 must stay in France (LU border ~27 km north)",
        )
        assertFalse(
            ParkingRegion.Luxembourg.intersectsQueryCircle(49.12, 6.18, radiusKm = 20.0),
            "Metz r=20 must not reach LU",
        )
        val codes = ParkingRegion.countryCodesIntersectingQueryCircle(49.20944, 6.14553, 20.0)
        assertTrue("FR" in codes)
        assertFalse("LU" in codes)
    }

    @Test
    fun luxembourgCity_intersectsLuxembourg() {
        assertTrue(
            ParkingRegion.Luxembourg.intersectsQueryCircle(49.6116, 6.1319, radiusKm = 5.0),
        )
        assertTrue(
            "LU" in ParkingRegion.countryCodesIntersectingQueryCircle(49.6116, 6.1319, 5.0),
        )
    }

    @Test
    fun thionville_r20_intersectsLuxembourg() {
        assertTrue(
            ParkingRegion.Luxembourg.intersectsQueryCircle(49.36, 6.17, radiusKm = 20.0),
            "Thionville is close enough that r=20 reaches LU",
        )
        assertTrue(
            "LU" in ParkingRegion.countryCodesIntersectingQueryCircle(49.36, 6.17, 20.0),
        )
    }

    @Test
    fun luxembourgProvider_skipsMetz_queriesLuxCity() = runBlocking {
        var hits = 0
        val engine = MockEngine {
            hits++
            error("geoportail must not be called from Metz")
        }
        val provider = LuxembourgRadarsProvider(
            LuxembourgRadarsClient(HttpClient(engine)),
            defaultRadiusKm = 20.0,
        )
        assertFalse(provider.shouldQuery(49.20944, 6.14553))
        assertTrue(
            provider.search(
                PoiSearchRequest(49.20944, 6.14553, categories = setOf(PoiCategory.Radar)),
            ).isEmpty(),
        )
        assertTrue(hits == 0, "Metz must not HTTP to Luxembourg radars")

        var luxHits = 0
        val luxEngine = MockEngine {
            luxHits++
            respond(
                """{"type":"FeatureCollection","features":[]}""",
                HttpStatusCode.OK,
            )
        }
        val luxProvider = LuxembourgRadarsProvider(
            LuxembourgRadarsClient(HttpClient(luxEngine)),
            defaultRadiusKm = 20.0,
        )
        assertTrue(luxProvider.shouldQuery(49.6116, 6.1319))
        luxProvider.search(
            PoiSearchRequest(49.6116, 6.1319, categories = setOf(PoiCategory.Radar)),
        )
        assertTrue(luxHits >= 1, "Luxembourg City must query the LU feed")
    }

    @Test
    fun thionvilleProvider_allowsLuQuery() {
        val provider = LuxembourgRadarsProvider(
            LuxembourgRadarsClient(HttpClient(MockEngine { error("not needed") })),
            defaultRadiusKm = 20.0,
        )
        assertTrue(provider.shouldQuery(49.36, 6.17))
    }
}
