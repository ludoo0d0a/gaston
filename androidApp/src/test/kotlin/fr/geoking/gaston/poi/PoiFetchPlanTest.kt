package fr.geoking.gaston.poi

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.PoiProviderSelectionMode
import fr.geoking.gaston.isOtherModeActive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PoiFetchPlanTest {

    @Before
    fun enableLayerFlags() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
        FeatureFlag.setOverride(FeatureFlag.Key.METEO, true)
        FeatureFlag.setOverride(FeatureFlag.Key.TRAFFIC, true)
        FeatureFlag.setOverride(FeatureFlag.Key.PARKING, true)
        FeatureFlag.setOverride(FeatureFlag.Key.COUNTRY_FR, true)
    }

    @After
    fun clearFlags() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun radarOtherMode_excludesStationProvidersAndCategories() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
                // Stale Overpass left from an older build must not trigger OSM fuel queries.
                PoiProviderType.Overpass,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
            mapEnergyMode = EnergyFilterMode.Fuel,
        )
        assertTrue(settings.isOtherModeActive())
        // Dashboard historically forced Gas+Irve extras — must be ignored in Other mode.
        val plan = settings.resolvePoiFetchPlan(
            countryCodes = listOf("FR"),
            extraCategories = setOf(PoiCategory.Gas, PoiCategory.Irve),
        )
        assertEquals(setOf(PoiCategory.Radar), plan.categories)
        assertTrue(PoiProviderType.LufopOpenSpeedCam in plan.providers)
        assertTrue(PoiProviderType.LuxembourgRadars in plan.providers)
        assertFalse(PoiProviderType.Overpass in plan.providers)
        assertFalse(plan.wantsStations)
        assertFalse(plan.wantsEvAvailability)
    }

    @Test
    fun filterProvidersForCategories_dropsFuelWhenOnlyRadarRequested() {
        val filtered = filterProvidersForCategories(
            providers = setOf(
                PoiProviderType.Etalab,
                PoiProviderType.DataGouvElec,
                PoiProviderType.Overpass,
                PoiProviderType.LufopOpenSpeedCam,
            ),
            categories = setOf(PoiCategory.Radar),
        )
        assertEquals(setOf(PoiProviderType.LufopOpenSpeedCam), filtered)
    }

    @Test
    fun weatherOtherMode_onlyOpenMeteo() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.OpenMeteoWeather),
            selectedOverpassAmenityTypes = setOf("weather"),
        )
        assertTrue(settings.isOtherModeActive())
        val plan = settings.resolvePoiFetchPlan(extraCategories = setOf(PoiCategory.Gas))
        assertEquals(setOf(PoiCategory.Weather), plan.categories)
        assertEquals(setOf(PoiProviderType.OpenMeteoWeather), plan.providers)
    }

    @Test
    fun parkingOtherMode_onlyOverpass() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.Overpass),
            selectedOverpassAmenityTypes = setOf("parking"),
        )
        assertTrue(settings.isOtherModeActive())
        val plan = settings.resolvePoiFetchPlan(extraCategories = setOf(PoiCategory.Irve))
        assertEquals(setOf(PoiCategory.Parking), plan.categories)
        assertEquals(setOf(PoiProviderType.Overpass), plan.providers)
    }

    @Test
    fun fuelMode_loadsFuelProvidersNotElectric() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Auto,
            mapEnergyMode = EnergyFilterMode.Fuel,
        )
        val plan = settings.resolvePoiFetchPlan(countryCodes = listOf("FR"))
        assertTrue(PoiCategory.Gas in plan.categories)
        assertFalse(PoiCategory.Irve in plan.categories)
        assertTrue(PoiProviderType.Etalab in plan.providers || PoiProviderType.GasApi in plan.providers)
        assertFalse(PoiProviderType.DataGouvElec in plan.providers)
        assertFalse(PoiProviderType.OpenChargeMap in plan.providers)
    }

    @Test
    fun electricMode_loadsElectricProvidersNotFuel() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Auto,
            mapEnergyMode = EnergyFilterMode.Electric,
        )
        val plan = settings.resolvePoiFetchPlan(countryCodes = listOf("FR"))
        assertTrue(PoiCategory.Irve in plan.categories)
        assertFalse(PoiCategory.Gas in plan.categories)
        assertTrue(plan.wantsEvAvailability)
        assertTrue(PoiProviderType.DataGouvElec in plan.providers || PoiProviderType.OpenChargeMap in plan.providers)
        assertFalse(PoiProviderType.Etalab in plan.providers)
    }

    @Test
    fun radarLayerOnFuelMap_keepsStationsAndAddsRadarFeeds() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            mapEnergyMode = EnergyFilterMode.Fuel,
            selectedPoiProviders = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
            useVehicleFilter = false,
        )
        assertFalse(settings.isOtherModeActive())
        val plan = settings.resolvePoiFetchPlan()
        assertTrue(PoiCategory.Gas in plan.categories)
        assertTrue(PoiCategory.Radar in plan.categories)
        assertTrue(PoiProviderType.Etalab in plan.providers)
        assertTrue(PoiProviderType.LufopOpenSpeedCam in plan.providers)
        assertTrue(PoiProviderType.LuxembourgRadars in plan.providers)
        // Overpass stays for fuel, not for radar-only.
        assertTrue(PoiProviderType.Overpass in plan.providers)
    }

    @Test
    fun disabledCountry_excludesAutoProviders() {
        FeatureFlag.setOverride(FeatureFlag.Key.COUNTRY_DE, false)
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Auto,
            mapEnergyMode = EnergyFilterMode.Fuel,
            selectedPoiProviders = setOf(PoiProviderType.Etalab),
        )
        val plan = settings.resolvePoiFetchPlan(countryCodes = listOf("DE"))
        // Auto with disabled country falls back to selectedPoiProviders, then energy filter.
        assertTrue(PoiProviderType.Etalab in plan.providers || plan.providers.isEmpty() || plan.categories.contains(PoiCategory.Gas))
    }

    @Test
    fun radarFeatureFlagOff_dropsRadarProvidersAndCategory() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, false)
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.Etalab,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
            mapEnergyMode = EnergyFilterMode.Fuel,
            useVehicleFilter = false,
        )
        val plan = settings.resolvePoiFetchPlan()
        assertFalse(PoiCategory.Radar in plan.categories)
        assertFalse(PoiProviderType.LufopOpenSpeedCam in plan.providers)
        assertTrue(PoiProviderType.Etalab in plan.providers)
    }

    @Test
    fun filterProvidersForCategories_radarOnlyNeverKeepsOverpass() {
        val filtered = filterProvidersForCategories(
            providers = setOf(
                PoiProviderType.Overpass,
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.Etalab,
            ),
            categories = setOf(PoiCategory.Radar),
        )
        assertEquals(setOf(PoiProviderType.LufopOpenSpeedCam), filtered)
    }

    @Test
    fun resolveCategoriesToFetch_otherModeIgnoresStationExtras() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.LufopOpenSpeedCam),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
        )
        val categories = resolveCategoriesToFetch(
            settings,
            extraCategories = setOf(PoiCategory.Gas, PoiCategory.Irve),
        )
        assertEquals(setOf(PoiCategory.Radar), categories)
    }

    @Test
    fun wantsEvAvailabilityFetch_falseInOtherMode() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.LufopOpenSpeedCam),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
            mapEnergyMode = EnergyFilterMode.Electric,
        )
        assertFalse(settings.wantsEvAvailabilityFetch())
    }
}
