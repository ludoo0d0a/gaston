package fr.geoking.gaston.poi

import fr.geoking.gaston.FeatureFlag
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IrveFrCloudflareTilesPolicyTest {

    @AfterTest
    fun tearDown() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun flagOff_stripsCloudflareTiles_keepsDirectProviders() {
        FeatureFlag.setResolved(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, false)
        val input = franceElectricProvidersDirect() + PoiProviderType.IrveFrCloudflareTiles
        val out = input.applyIrveFrCloudflareTilesFlag(enabled = false, countryCodes = listOf("FR"))
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in out)
        assertTrue(PoiProviderType.DataGouvElec in out)
        assertTrue(PoiProviderType.QualiCharge in out)
        assertTrue(PoiProviderType.OpenChargeMap in out)
    }

    @Test
    fun flagOn_franceOnly_replacesStaticIrveWithCloudflareTiles() {
        val input = franceElectricProvidersDirect()
        val out = input.applyIrveFrCloudflareTilesFlag(enabled = true, countryCodes = listOf("FR"))
        assertTrue(PoiProviderType.IrveFrCloudflareTiles in out)
        assertFalse(PoiProviderType.DataGouvElec in out)
        assertFalse(PoiProviderType.QualiCharge in out)
        assertFalse(PoiProviderType.Gireve in out)
        assertFalse(PoiProviderType.OpenChargeMap in out)
        assertTrue(PoiProviderType.Atlante in out)
        assertTrue(PoiProviderType.Freshmile in out)
        assertTrue(PoiProviderType.EcoMovement in out)
    }

    @Test
    fun flagOn_frPlusLu_keepsOpenChargeMapForLu() {
        val input = franceElectricProvidersDirect() + setOf(
            PoiProviderType.Chargy,
            PoiProviderType.OpenChargeMap,
        )
        val out = input.applyIrveFrCloudflareTilesFlag(
            enabled = true,
            countryCodes = listOf("FR", "LU"),
        )
        assertTrue(PoiProviderType.IrveFrCloudflareTiles in out)
        assertFalse(PoiProviderType.DataGouvElec in out)
        assertTrue(PoiProviderType.OpenChargeMap in out)
        assertTrue(PoiProviderType.Chargy in out)
    }

    @Test
    fun flagOn_nonFrance_stripsCloudflareTiles() {
        val input = setOf(
            PoiProviderType.Chargy,
            PoiProviderType.OpenChargeMap,
            PoiProviderType.IrveFrCloudflareTiles,
        )
        val out = input.applyIrveFrCloudflareTilesFlag(
            enabled = true,
            countryCodes = listOf("LU"),
        )
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in out)
        assertTrue(PoiProviderType.OpenChargeMap in out)
    }

    @Test
    fun autoProviders_france_respectsFlag() {
        FeatureFlag.clearOverrides()
        val direct = autoProvidersForCountries(
            countryCodes = listOf("FR"),
            wantFuel = false,
            wantElectric = true,
            fallbackManual = emptySet(),
        )
        assertTrue(PoiProviderType.DataGouvElec in direct)
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in direct)

        FeatureFlag.setOverride(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, true)
        val tiled = autoProvidersForCountries(
            countryCodes = listOf("FR"),
            wantFuel = false,
            wantElectric = true,
            fallbackManual = emptySet(),
        )
        assertTrue(PoiProviderType.IrveFrCloudflareTiles in tiled)
        assertFalse(PoiProviderType.DataGouvElec in tiled)
        assertFalse(PoiProviderType.QualiCharge in tiled)
        assertFalse(PoiProviderType.OpenChargeMap in tiled)
    }

    @Test
    fun autoProviders_fuelOnly_neverAddsIrveCloudflare() {
        FeatureFlag.setOverride(FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES, true)
        val fuel = autoProvidersForCountries(
            countryCodes = listOf("FR"),
            wantFuel = true,
            wantElectric = false,
            fallbackManual = emptySet(),
        )
        assertFalse(fuel.any { it.providesElectric })
        assertFalse(PoiProviderType.IrveFrCloudflareTiles in fuel)
        assertTrue(PoiProviderType.Etalab in fuel)
    }

    @Test
    fun defaultFlag_isOff() {
        FeatureFlag.clearOverrides()
        assertEquals(false, FeatureFlag.Key.IRVE_FR_CLOUDFLARE_TILES.default)
        assertFalse(FeatureFlag.IRVE_FR_CLOUDFLARE_TILES)
    }
}
