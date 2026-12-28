package fr.geoking.gaston.ui.map

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.PoiProviderSelectionMode
import fr.geoking.gaston.effectiveAllowedCategories
import fr.geoking.gaston.isOtherModeActive
import fr.geoking.gaston.matchesAllowedCategories
import fr.geoking.gaston.poi.CheapestEnergyScope
import fr.geoking.gaston.poi.CheapestStationsMode
import fr.geoking.gaston.poi.FuelPrice
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.ui.components.SearchMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Cheapest FAB must not keep fuel pins after switching to Lieux → Zone de danger,
 * and Plus / EV modes must stay energy-scoped.
 */
class CheapestFilterModeTransitionTest {

    @Before
    fun enableRadar() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @After
    fun clearFlags() {
        FeatureFlag.clearOverrides()
    }

    private fun gas(id: String, price: Double) = Poi(
        id = id,
        name = "TotalEnergies $id",
        latitude = 48.85,
        longitude = 2.35,
        address = "Paris",
        brand = "TotalEnergies",
        poiCategory = PoiCategory.Gas,
        fuelPrices = listOf(FuelPrice(fuelName = "Gazole", price = price)),
    )

    private fun radar(id: String) = Poi(
        id = id,
        name = "Radar",
        latitude = 48.86,
        longitude = 2.36,
        address = "",
        poiCategory = PoiCategory.Radar,
    )

    @Test
    fun cheapestFilter_resetsWhenLeavingFuelForOther() {
        val mode = CheapestStationsMode.TOP_6
        assertFalse(mode.isCompatibleWith(CheapestEnergyScope.Other))
        val coerced = coerceCheapestModeForScope(mode, SearchMode.Other.toCheapestEnergyScope())
        assertEquals(CheapestStationsMode.OFF, coerced)
    }

    @Test
    fun cheapestFilter_fuelModeNotKeptInElectric() {
        val coerced = coerceCheapestModeForScope(
            CheapestStationsMode.TOP_15,
            SearchMode.EV.toCheapestEnergyScope(),
        )
        assertEquals(CheapestStationsMode.OFF, coerced)
    }

    @Test
    fun cheapestFilter_evModeNotKeptInFuel() {
        val coerced = coerceCheapestModeForScope(
            CheapestStationsMode.EV_FAST_AVAILABLE,
            SearchMode.Fuel.toCheapestEnergyScope(),
        )
        assertEquals(CheapestStationsMode.OFF, coerced)
    }

    @Test
    fun applyCheapest_inactiveInOtherReturnsBase() {
        val base = listOf(gas("a", 1.99), gas("b", 2.10), radar("r1"))
        val displayed = applyCheapestModeForMap(
            basePois = base,
            mode = CheapestStationsMode.TOP_6,
            searchMode = SearchMode.Other,
            settings = AppSettings(),
            isLuxembourg = false,
            fromLat = 48.85,
            fromLon = 2.35,
            headingDegrees = null,
        )
        assertEquals(3, displayed.size)
        assertTrue(displayed.any { it.poiCategory == PoiCategory.Radar })
    }

    @Test
    fun applyCheapest_fuelTop6FiltersStationsOnly() {
        val base = listOf(gas("a", 1.99), gas("b", 2.10), gas("c", 1.80), radar("r1"))
        val displayed = applyCheapestModeForMap(
            basePois = base,
            mode = CheapestStationsMode.TOP_6,
            searchMode = SearchMode.Fuel,
            settings = AppSettings(selectedMapEnergyTypes = setOf("gazole")),
            isLuxembourg = false,
            fromLat = 48.85,
            fromLon = 2.35,
            headingDegrees = null,
        )
        assertTrue(displayed.all { it.poiCategory == PoiCategory.Gas })
        assertTrue(displayed.none { it.poiCategory == PoiCategory.Radar })
        assertTrue(displayed.size <= 6)
    }

    @Test
    fun shouldShowCheapestFab_hiddenInOther() {
        assertFalse(
            shouldShowCheapestFab(
                SearchMode.Other,
                CheapestStationsMode.TOP_6,
                listOf(gas("a", 1.5)),
            ),
        )
    }

    @Test
    fun shouldShowCheapestFab_visibleInFuelWithPrices() {
        assertTrue(
            shouldShowCheapestFab(
                SearchMode.Fuel,
                CheapestStationsMode.OFF,
                listOf(gas("a", 1.5)),
            ),
        )
    }

    @Test
    fun radarOnlySettings_dropCheapestStationsFromDisplayList() {
        val radarSettings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
        )
        assertTrue(radarSettings.isOtherModeActive())
        val allowed = radarSettings.effectiveAllowedCategories()
        val afterModeSwitch = listOf(gas("cheap1", 1.90), gas("cheap2", 1.95), radar("r1"))
            .filter { it.matchesAllowedCategories(allowed, primaryOnly = true) }
        assertEquals(listOf("r1"), afterModeSwitch.map { it.id })
        assertFalse(afterModeSwitch.any { it.poiCategory == PoiCategory.Gas })
    }

    @Test
    fun nextOnTap_fromPlusEntersTop6() {
        assertEquals(
            CheapestStationsMode.TOP_6,
            CheapestStationsMode.OPEN_24H.nextOnTap(CheapestEnergyScope.Fuel),
        )
    }
}
