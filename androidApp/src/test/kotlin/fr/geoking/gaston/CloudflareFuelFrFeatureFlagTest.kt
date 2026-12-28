package fr.geoking.gaston

import fr.geoking.gaston.poi.PoiProviderType
import fr.geoking.gaston.poi.autoProvidersForCountries
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudflareFuelFrFeatureFlagTest {

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun autoFrUsesLocalProvidersWhenFlagOff() {
        assertFalse(FeatureFlag.CLOUDFLARE_FUEL_FR_API)
        val providers = autoProvidersForCountries(
            countryCodes = listOf("FR"),
            wantFuel = true,
            wantElectric = false,
            fallbackManual = emptySet(),
        )
        assertTrue(PoiProviderType.Etalab in providers)
        assertTrue(PoiProviderType.GasApi in providers)
        assertFalse(PoiProviderType.CloudflareFuelFr in providers)
    }

    @Test
    fun autoFrUsesCloudflareTilesWhenFlagOn() {
        FeatureFlag.setResolved(FeatureFlag.Key.CLOUDFLARE_FUEL_FR_API, true)
        val providers = autoProvidersForCountries(
            countryCodes = listOf("FR"),
            wantFuel = true,
            wantElectric = false,
            fallbackManual = emptySet(),
        )
        assertTrue(PoiProviderType.CloudflareFuelFr in providers)
        assertFalse(PoiProviderType.Etalab in providers)
        assertFalse(PoiProviderType.GasApi in providers)
    }

    @Test
    fun flagDoesNotLeakIntoElectricOnlyAuto() {
        FeatureFlag.setResolved(FeatureFlag.Key.CLOUDFLARE_FUEL_FR_API, true)
        val providers = autoProvidersForCountries(
            countryCodes = listOf("FR"),
            wantFuel = false,
            wantElectric = true,
            fallbackManual = emptySet(),
        )
        assertFalse(PoiProviderType.CloudflareFuelFr in providers)
        assertTrue(providers.any { it.providesElectric })
    }

    @Test
    fun applyToggleRemovesCloudflareWhenFlagOff() {
        val result = applyCloudflareFuelFrToggle(
            providers = setOf(PoiProviderType.CloudflareFuelFr, PoiProviderType.DataGouvElec),
            wantFuel = true,
            enabledCountries = listOf("FR"),
        )
        assertFalse(PoiProviderType.CloudflareFuelFr in result)
        assertTrue(PoiProviderType.DataGouvElec in result)
    }

    @Test
    fun applyToggleReplacesLocalFrFuelWhenFlagOn() {
        FeatureFlag.setResolved(FeatureFlag.Key.CLOUDFLARE_FUEL_FR_API, true)
        val result = applyCloudflareFuelFrToggle(
            providers = setOf(
                PoiProviderType.Etalab,
                PoiProviderType.GasApi,
                PoiProviderType.DataGouvElec,
            ),
            wantFuel = true,
            enabledCountries = listOf("FR"),
        )
        assertTrue(PoiProviderType.CloudflareFuelFr in result)
        assertFalse(PoiProviderType.Etalab in result)
        assertFalse(PoiProviderType.GasApi in result)
        assertTrue(PoiProviderType.DataGouvElec in result)
    }

    @Test
    fun radarOnlyCountriesDoNotGainFuelTiles() {
        FeatureFlag.setResolved(FeatureFlag.Key.CLOUDFLARE_FUEL_FR_API, true)
        val result = applyCloudflareFuelFrToggle(
            providers = setOf(PoiProviderType.LufopOpenSpeedCam),
            wantFuel = false,
            enabledCountries = listOf("FR"),
        )
        assertFalse(PoiProviderType.CloudflareFuelFr in result)
    }
}
