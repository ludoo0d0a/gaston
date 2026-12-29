package fr.geoking.gaston

import fr.geoking.gaston.poi.EnergyFilterMode
import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.ui.overpassAmenityOptionsForUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * GAS-33: [SettingsManager.setOtherMode] must enter Other mode with default FeatureFlags
 * (PARKING / RADAR / METEO off). Existing suites force PARKING=true and hide the bug.
 */
@RunWith(RobolectricTestRunner::class)
class SetOtherModeDefaultFlagsTest {

    @Before
    fun assertDefaultFlags() {
        FeatureFlag.clearOverrides()
        assertFalse("PARKING must stay off (production default)", FeatureFlag.PARKING)
        assertFalse(FeatureFlag.RADAR)
        assertFalse(FeatureFlag.METEO)
    }

    @After
    fun clearFeatureFlagOverrides() {
        FeatureFlag.clearOverrides()
    }

    private fun manager(): SettingsManager =
        SettingsManager(RuntimeEnvironment.getApplication(), firestoreSync = null)

    private fun firstAllowedNonRadarNonWeather(): String {
        val id = overpassAmenityOptionsForUi()
            .map { it.first }
            .first { it != "speed_camera" && it != "weather" }
        assertEquals("toilets", id)
        return id
    }

    @Test
    fun setOtherMode_noArg_entersOtherWithFirstAllowedAmenity() {
        val manager = manager()
        val expected = firstAllowedNonRadarNonWeather()

        manager.setOtherMode()

        val after = manager.settings.value
        assertTrue(after.isOtherModeActive())
        assertEquals(setOf(expected), after.selectedOverpassAmenityTypes)
        assertFalse(after.mapTrafficEnabled)
        assertEquals(setOf(PoiProviderType.Overpass), after.selectedPoiProviders)
        assertFalse("parking" in after.selectedOverpassAmenityTypes)
        assertFalse("speed_camera" in after.selectedOverpassAmenityTypes)
    }

    @Test
    fun setOtherMode_noArg_restoresLastAllowedCategory() {
        val manager = manager()
        manager.setOtherMode("toilets")
        manager.setOverpassAmenityTypes(setOf("restaurant"))
        manager.setEnergyFilterMode(EnergyFilterMode.Fuel)
        assertFalse(manager.settings.value.isOtherModeActive())

        manager.setOtherMode()

        val after = manager.settings.value
        assertTrue(after.isOtherModeActive())
        assertEquals(setOf("restaurant"), after.selectedOverpassAmenityTypes)
    }

    @Test
    fun setOtherMode_noArg_skipsDisabledLastCategory() {
        val manager = manager()
        FeatureFlag.setOverride(FeatureFlag.Key.PARKING, true)
        manager.setOtherMode("parking")
        assertEquals(setOf("parking"), manager.settings.value.lastOtherAmenityTypes)

        FeatureFlag.clearOverrides()
        assertFalse(FeatureFlag.PARKING)

        manager.setOtherMode()

        val after = manager.settings.value
        assertTrue(after.isOtherModeActive())
        assertEquals(setOf(firstAllowedNonRadarNonWeather()), after.selectedOverpassAmenityTypes)
        assertFalse("parking" in after.selectedOverpassAmenityTypes)
    }

    @Test
    fun setOtherMode_explicitParking_stillNoOpWhenFlagOff() {
        val manager = manager()
        val before = manager.settings.value

        manager.setOtherMode("parking")

        assertEquals(before, manager.settings.value)
        assertFalse(manager.settings.value.isOtherModeActive())
    }

    @Test
    fun trafficDeselect_viaNoArg_entersOtherWithAllowedAmenity() {
        FeatureFlag.setOverride(FeatureFlag.Key.TRAFFIC, true)
        val manager = manager()
        manager.setTrafficMode()
        assertTrue(manager.settings.value.mapTrafficEnabled)
        assertTrue(manager.settings.value.isOtherModeActive())

        // Same path as SearchCategorySelector traffic chip deselect after GAS-33.
        manager.setOtherMode()

        val after = manager.settings.value
        assertTrue(after.isOtherModeActive())
        assertFalse(after.mapTrafficEnabled)
        assertEquals(setOf(firstAllowedNonRadarNonWeather()), after.selectedOverpassAmenityTypes)
    }

    @Test
    fun fuel_to_lieux_to_fuel_roundTrip() {
        val manager = manager()
        manager.setEnergyFilterMode(EnergyFilterMode.Fuel)
        assertFalse(manager.settings.value.isOtherModeActive())

        manager.setOtherMode()
        assertTrue(manager.settings.value.isOtherModeActive())
        assertEquals(
            setOf(firstAllowedNonRadarNonWeather()),
            manager.settings.value.selectedOverpassAmenityTypes,
        )

        manager.setEnergyFilterMode(EnergyFilterMode.Fuel)
        assertFalse(manager.settings.value.isOtherModeActive())
        assertTrue(manager.settings.value.selectedOverpassAmenityTypes.isEmpty())
    }
}
