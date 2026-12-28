package fr.geoking.gaston.poi

import fr.geoking.gaston.api.routex.PoiAmenities
import fr.geoking.gaston.shared.location.bearingDegrees
import fr.geoking.gaston.shared.location.estimateDrivingMinutes
import fr.geoking.gaston.shared.location.estimateRoadKm
import fr.geoking.gaston.shared.location.isWithinForwardCone
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheapestStationsFilterTest {

    private val originLat = 48.8566
    private val originLon = 2.3522
    private val fuelIds = setOf("gazole")
    private val now: Instant = Instant.parse("2026-06-15T12:00:00Z")

    private fun gas(
        id: String,
        price: Double,
        lat: Double = originLat,
        lon: Double = originLon,
        brand: String? = "Total",
        updatedAt: String? = "2026-06-15T10:00:00Z",
        outOfStock: Boolean = false,
        open24h: Boolean? = null,
        motorway: Boolean? = null,
        isOnHighway: Boolean = false,
    ) = Poi(
        id = id,
        name = "$brand $id",
        address = "Paris",
        latitude = lat,
        longitude = lon,
        brand = brand,
        poiCategory = PoiCategory.Gas,
        isOnHighway = isOnHighway,
        fuelPrices = listOf(
            FuelPrice(fuelName = "Gazole", price = price, updatedAt = updatedAt, outOfStock = outOfStock),
        ),
        amenities = if (open24h != null || motorway != null) {
            PoiAmenities(open24h = open24h, motorwayIndicator = motorway)
        } else {
            null
        },
    )

    private fun ev(
        id: String,
        powerKw: Double,
        available: Int?,
        lat: Double = originLat,
        lon: Double = originLon,
    ) = Poi(
        id = id,
        name = "Charger $id",
        address = "Paris",
        latitude = lat,
        longitude = lon,
        isElectric = true,
        poiCategory = PoiCategory.Irve,
        powerKw = powerKw,
        irveDetails = IrveDetails(availableConnectors = available, totalConnectors = 4),
    )

    private fun ctx(
        mode: CheapestStationsMode,
        brands: Set<String> = emptySet(),
        heading: Float? = null,
    ) = CheapestFilterContext(
        mode = mode,
        selectedFuelIds = fuelIds,
        isLuxembourg = false,
        fromLat = originLat,
        fromLon = originLon,
        headingDegrees = heading,
        preferredBrandIds = brands,
        now = now,
        consumptionLper100km = 7.0,
    )

    @Test
    fun tapCycle_advancesThroughFiveBaseStates() {
        var mode = CheapestStationsMode.OFF
        val expected = listOf(
            CheapestStationsMode.TOP_6,
            CheapestStationsMode.TOP_15,
            CheapestStationsMode.TOP_10_UNDER_10_MIN,
            CheapestStationsMode.TOP_10_UNDER_5_MIN,
            CheapestStationsMode.OFF,
        )
        for (next in expected) {
            mode = mode.nextOnTap(CheapestEnergyScope.Fuel)
            assertEquals(next, mode)
        }
    }

    @Test
    fun tapCycle_plusModeReentersAtTop6() {
        val next = CheapestStationsMode.BEST_REAL_COST.nextOnTap(CheapestEnergyScope.Fuel)
        assertEquals(CheapestStationsMode.TOP_6, next)
    }

    @Test
    fun tapCycle_electricTogglesEvFast() {
        assertEquals(
            CheapestStationsMode.EV_FAST_AVAILABLE,
            CheapestStationsMode.OFF.nextOnTap(CheapestEnergyScope.Electric),
        )
        assertEquals(
            CheapestStationsMode.OFF,
            CheapestStationsMode.EV_FAST_AVAILABLE.nextOnTap(CheapestEnergyScope.Electric),
        )
    }

    @Test
    fun plusModes_notInTapCycle() {
        CheapestStationsMode.plusModes.forEach { mode ->
            assertFalse(mode.isTapCycleMode)
            assertTrue(mode.isPlusMode)
        }
    }

    @Test
    fun energyCompatibility_scopesFuelAndElectric() {
        assertTrue(CheapestStationsMode.TOP_6.isCompatibleWith(CheapestEnergyScope.Fuel))
        assertFalse(CheapestStationsMode.TOP_6.isCompatibleWith(CheapestEnergyScope.Electric))
        assertTrue(CheapestStationsMode.EV_FAST_AVAILABLE.isCompatibleWith(CheapestEnergyScope.Electric))
        assertFalse(CheapestStationsMode.EV_FAST_AVAILABLE.isCompatibleWith(CheapestEnergyScope.Fuel))
        assertTrue(CheapestStationsMode.OFF.isCompatibleWith(CheapestEnergyScope.Other))
    }

    @Test
    fun top6_keepsSixCheapest() {
        val pois = (1..10).map { i ->
            gas("g$i", price = 1.0 + i * 0.05, lat = originLat + i * 0.001)
        }
        val result = CheapestStationsFilter.apply(pois, ctx(CheapestStationsMode.TOP_6))
        assertEquals(6, result.size)
        assertEquals("g1", result.first().id)
    }

    @Test
    fun top10Under5Min_filtersByDriveTime() {
        // ~0.01 deg ≈ 1.1 km → ~2.1 min at defaults; far station beyond 5 min
        val near = gas("near", 1.80, lat = originLat + 0.01)
        val far = gas("far", 1.50, lat = originLat + 0.25) // ~36 km road → well over 5 min
        val midPriceNear = gas("mid", 1.70, lat = originLat + 0.012)
        val driveFar = estimateDrivingMinutes(originLat, originLon, far.latitude, far.longitude)
        assertTrue(driveFar > 5.0, "far station should exceed 5 min (was $driveFar)")

        val result = CheapestStationsFilter.apply(
            listOf(near, far, midPriceNear),
            ctx(CheapestStationsMode.TOP_10_UNDER_5_MIN),
        )
        assertTrue(result.none { it.id == "far" })
        assertTrue(result.any { it.id == "near" })
    }

    @Test
    fun bestRealCost_prefersCloserWhenPriceSimilar() {
        val cheapFar = gas("cheap-far", 1.50, lat = originLat + 0.20)
        val midNear = gas("mid-near", 1.55, lat = originLat + 0.01)
        val result = CheapestStationsFilter.apply(
            listOf(cheapFar, midNear),
            ctx(CheapestStationsMode.BEST_REAL_COST),
        )
        // Near mid price often wins over far cheap once detour fuel is counted
        val roadFar = estimateRoadKm(originLat, originLon, cheapFar.latitude, cheapFar.longitude)
        val roadNear = estimateRoadKm(originLat, originLon, midNear.latitude, midNear.longitude)
        val costFar = CheapestStationsFilter.estimateRealTotalCost(1.50, roadFar)
        val costNear = CheapestStationsFilter.estimateRealTotalCost(1.55, roadNear)
        assertEquals(if (costNear <= costFar) "mid-near" else "cheap-far", result.first().id)
    }

    @Test
    fun aheadOnRoute_keepsForwardConeOnly() {
        val heading = 0f // north
        val north = gas("north", 1.60, lat = originLat + 0.05, lon = originLon)
        val south = gas("south", 1.40, lat = originLat - 0.05, lon = originLon)
        assertTrue(
            isWithinForwardCone(originLat, originLon, 0.0, north.latitude, north.longitude),
        )
        assertFalse(
            isWithinForwardCone(originLat, originLon, 0.0, south.latitude, south.longitude),
        )
        val result = CheapestStationsFilter.apply(
            listOf(north, south),
            ctx(CheapestStationsMode.AHEAD_ON_ROUTE, heading = heading),
        )
        assertEquals(listOf("north"), result.map { it.id })
    }

    @Test
    fun aheadOnRoute_withoutHeading_fallsBackToCheapest() {
        val a = gas("a", 1.40, lat = originLat + 0.01)
        val b = gas("b", 1.60, lat = originLat + 0.02)
        val result = CheapestStationsFilter.apply(
            listOf(a, b),
            ctx(CheapestStationsMode.AHEAD_ON_ROUTE, heading = null),
        )
        assertEquals("a", result.first().id)
    }

    @Test
    fun open24h_keepsOnlyFlaggedStations() {
        val open = gas("open", 1.70, open24h = true)
        val closed = gas("closed", 1.50, open24h = false)
        val unknown = gas("unknown", 1.40)
        val result = CheapestStationsFilter.apply(
            listOf(open, closed, unknown),
            ctx(CheapestStationsMode.OPEN_24H),
        )
        assertEquals(listOf("open"), result.map { it.id })
    }

    @Test
    fun offHighway_excludesMotorwayStations() {
        val city = gas("city", 1.60, isOnHighway = false)
        val hwy = gas("hwy", 1.40, isOnHighway = true, motorway = true)
        val result = CheapestStationsFilter.apply(
            listOf(city, hwy),
            ctx(CheapestStationsMode.OFF_HIGHWAY),
        )
        assertEquals(listOf("city"), result.map { it.id })
    }

    @Test
    fun freshInStock_dropsStaleAndOutOfStock() {
        val fresh = gas("fresh", 1.60, updatedAt = "2026-06-15T08:00:00Z")
        val stale = gas("stale", 1.40, updatedAt = "2026-06-01T08:00:00Z")
        val oos = gas("oos", 1.30, outOfStock = true, updatedAt = "2026-06-15T08:00:00Z")
        assertTrue(CheapestStationsFilter.isFreshInStock(fresh, fuelIds, now))
        assertFalse(CheapestStationsFilter.isFreshInStock(stale, fuelIds, now))
        assertFalse(CheapestStationsFilter.isFreshInStock(oos, fuelIds, now))
        val result = CheapestStationsFilter.apply(
            listOf(fresh, stale, oos),
            ctx(CheapestStationsMode.FRESH_IN_STOCK),
        )
        assertEquals(listOf("fresh"), result.map { it.id })
    }

    @Test
    fun evFastAvailable_requiresPowerAndConnectors() {
        val ok = ev("ok", powerKw = 150.0, available = 3, lat = originLat + 0.01)
        val slow = ev("slow", powerKw = 50.0, available = 4)
        val busy = ev("busy", powerKw = 150.0, available = 1)
        val result = CheapestStationsFilter.apply(
            listOf(ok, slow, busy),
            ctx(CheapestStationsMode.EV_FAST_AVAILABLE),
        )
        assertEquals(listOf("ok"), result.map { it.id })
    }

    @Test
    fun myBrands_filtersPreferredAndEmptyBrandsYieldsEmpty() {
        val total = gas("t", 1.70, brand = "TotalEnergies")
        val shell = gas("s", 1.50, brand = "Shell")
        assertTrue(
            CheapestStationsFilter.apply(
                listOf(total, shell),
                ctx(CheapestStationsMode.MY_BRANDS, brands = emptySet()),
            ).isEmpty(),
        )
        val result = CheapestStationsFilter.apply(
            listOf(total, shell),
            ctx(CheapestStationsMode.MY_BRANDS, brands = setOf("total")),
        )
        assertEquals(listOf("t"), result.map { it.id })
    }

    @Test
    fun offMode_returnsInputUnchanged() {
        val pois = listOf(gas("a", 1.5), gas("b", 1.6))
        assertEquals(pois, CheapestStationsFilter.apply(pois, ctx(CheapestStationsMode.OFF)))
    }

    @Test
    fun bearingHelper_pointsNorth() {
        val b = bearingDegrees(originLat, originLon, originLat + 0.1, originLon)
        assertTrue(b < 5.0 || b > 355.0, "expected ~0°, got $b")
    }
}
