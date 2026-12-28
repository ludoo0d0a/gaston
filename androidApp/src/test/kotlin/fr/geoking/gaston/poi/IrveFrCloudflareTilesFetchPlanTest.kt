package fr.geoking.gaston.poi

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.PoiProviderSelectionMode
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Isolation: IRVE Cloudflare tiles only when the feature flag is ON and electric
 * categories are requested — never in fuel-only or radar-only modes.
 */
class IrveFrCloudflareTilesFetchPlanTest {

    @After
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    private fun electricSettings(providers: Set<PoiProviderType>) = AppSettings(
        poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
        selectedPoiProviders = providers,
        mapEnergyMode = EnergyFilterMode.Electric,
        selectedOverpassAmenityTypes = emptySet(),
    )

    private fun fuelSettings(providers: Set<PoiProviderType>) = AppSettings(
        poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
        selectedPoiProviders = providers,
        mapEnergyMode = EnergyFilterMode.Fuel,
        selectedOverpassAmenityTypes = emptySet(),
    )

    private fun radarOnlySettings() = AppSettings(
        poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
        selectedPoiProviders = setOf(PoiProviderType.LufopOpenSpeedCam),
        mapEnergyMode = EnergyFilterMode.Fuel,
        selectedOverpassAmenityTypes = setOf("speed_camera"),
    )

    @Test
    fun flagOff_electric_usesDirectProviders_notCloudflare() {
        FeatureFlag.setResolved(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, false)
        FeatureFlag.setResolved(FeatureFlag.Key.RADAR, true)
        val plan = electricSettings(franceElectricProvidersDirect())
            .resolvePoiFetchPlan(countryCodes = listOf("FR"))
        assertTrue(PoiCategory.Irve in plan.categories)
        assertTrue(PoiProviderType.DataGouvElec in plan.providers)
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in plan.providers)
    }

    @Test
    fun flagOn_electric_usesCloudflare_notStaticFr() {
        FeatureFlag.setOverride(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, true)
        val plan = electricSettings(franceElectricProvidersDirect())
            .resolvePoiFetchPlan(countryCodes = listOf("FR"))
        assertTrue(PoiCategory.Irve in plan.categories)
        assertTrue(PoiProviderType.IrveFrCloudflareTiles in plan.providers)
        assertFalse(PoiProviderType.DataGouvElec in plan.providers)
        assertFalse(PoiProviderType.QualiCharge in plan.providers)
        assertFalse(PoiProviderType.OpenChargeMap in plan.providers)
    }

    @Test
    fun flagOn_fuelOnly_neverCallsIrveCloudflare() {
        FeatureFlag.setOverride(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, true)
        val plan = fuelSettings(
            setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec),
        ).resolvePoiFetchPlan(countryCodes = listOf("FR"))
        assertTrue(PoiCategory.Gas in plan.categories)
        assertFalse(PoiCategory.Irve in plan.categories)
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in plan.providers)
        assertFalse(PoiProviderType.DataGouvElec in plan.providers)
    }

    @Test
    fun flagOn_radarOnly_neverCallsIrveCloudflare() {
        FeatureFlag.setOverride(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, true)
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
        val plan = radarOnlySettings().resolvePoiFetchPlan(countryCodes = listOf("FR"))
        assertTrue(PoiCategory.Radar in plan.categories)
        assertFalse(PoiCategory.Irve in plan.categories)
        assertFalse(plan.providers.any { it.providesElectric })
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in plan.providers)
    }
}
