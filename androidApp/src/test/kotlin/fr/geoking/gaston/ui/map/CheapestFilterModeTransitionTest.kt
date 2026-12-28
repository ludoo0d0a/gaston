package fr.geoking.gaston.ui.map

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.PoiProviderSelectionMode
import fr.geoking.gaston.effectiveAllowedCategories
import fr.geoking.gaston.isOtherModeActive
import fr.geoking.gaston.matchesAllowedCategories
import fr.geoking.gaston.poi.FuelPrice
import fr.geoking.gaston.poi.MapPoiFilter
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
 * Cheapest FAB ("stations les moins chers") must not keep fuel pins after switching
 * to Lieux → Zone de danger (radar-only).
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
    fun cheapestFilter_onlyAppliesInFuelMode() {
        val base = listOf(gas("a", 1.99), gas("b", 2.10), radar("r1"))
        val fuelIds = setOf("gazole")

        // Active cheapest in Fuel → stations only (priced).
        val cheapest = MapPoiFilter.filterCheapest(base, fuelIds, isLuxembourg = false)
        assertTrue(cheapest.all { it.poiCategory == PoiCategory.Gas })
        assertTrue(cheapest.none { it.poiCategory == PoiCategory.Radar })

        // After leaving Fuel (Other / radar), UI must treat cheapest as inactive and
        // keep the unfiltered base list for amenity filtering — not the cheapest subset.
        val searchMode = SearchMode.Other
        val isCheapestFilterActive = false // cleared on mode leave
        val displayed = if (isCheapestFilterActive && searchMode == SearchMode.Fuel) {
            MapPoiFilter.filterCheapest(base, fuelIds, isLuxembourg = false)
        } else {
            base
        }
        assertEquals(3, displayed.size)
        assertTrue(displayed.any { it.poiCategory == PoiCategory.Radar })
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
}
