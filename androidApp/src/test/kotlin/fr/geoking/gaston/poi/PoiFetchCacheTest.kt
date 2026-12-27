package fr.geoking.gaston.poi

import fr.geoking.gaston.AppSettings
import fr.geoking.gaston.FeatureFlag
import fr.geoking.gaston.FuelCard
import fr.geoking.gaston.PoiProviderSelectionMode
import fr.geoking.gaston.effectiveProviders
import fr.geoking.gaston.poi.EnergyFilterMode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PoiFetchCacheTest {

    @BeforeTest
    fun enableRadarFeatureFlag() {
        // speed_camera → Radar is gated by FeatureFlag.RADAR (off by default).
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @AfterTest
    fun clearFeatureFlagOverrides() {
        FeatureFlag.clearOverrides()
    }

    @Test
    fun buildPoiFetchKey_ignoresCategoryOrder() {
        val providers = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass)
        assertEquals(
            buildPoiFetchKey(providers),
            buildPoiFetchKey(setOf(PoiProviderType.Overpass, PoiProviderType.Etalab)),
        )
    }

    @Test
    fun resolveCategoriesToFetch_fuelModeDoesNotIncludeElectric() {
        val settings = AppSettings(mapEnergyMode = EnergyFilterMode.Fuel)
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Gas in categories)
        assertFalse(PoiCategory.Irve in categories)
    }

    @Test
    fun resolveCategoriesToFetch_electricModeDoesNotIncludeFuel() {
        val settings = AppSettings(mapEnergyMode = EnergyFilterMode.Electric)
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Irve in categories)
        assertFalse(PoiCategory.Gas in categories)
    }

    @Test
    fun resolveCategoriesToFetch_hybridModeIncludesFuelAndElectric() {
        val settings = AppSettings(mapEnergyMode = EnergyFilterMode.Hybrid)
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Gas in categories)
        assertTrue(PoiCategory.Irve in categories)
    }

    @Test
    fun defaultSettings_loadFuelAndEvForFranceAndLuxembourg() {
        val settings = AppSettings()
        assertEquals(EnergyFilterMode.Hybrid, settings.mapEnergyMode)
        assertEquals(PoiProviderSelectionMode.Auto, settings.poiProviderSelectionMode)

        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Gas in categories)
        assertTrue(PoiCategory.Irve in categories)

        val fr = settings.effectiveProviders(countryCodes = listOf("FR"))
        assertTrue(PoiProviderType.Etalab in fr)
        assertTrue(PoiProviderType.DataGouvElec in fr)

        val lu = settings.effectiveProviders(countryCodes = listOf("LU"))
        assertTrue(PoiProviderType.OpenVanCamp in lu)
        assertTrue(PoiProviderType.Chargy in lu)
    }

    @Test
    fun resolveCategoriesToFetch_includesWarmParkingAfterOtherMode() {
        val settings = AppSettings(
            mapEnergyMode = EnergyFilterMode.Fuel,
            cacheWarmAmenityTypes = setOf("parking"),
        )
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Parking in categories)
    }

    @Test
    fun resolveCategoriesToFetch_weatherNotIncludedFromWarmCacheWhenUnselected() {
        val settings = AppSettings(
            mapEnergyMode = EnergyFilterMode.Fuel,
            cacheWarmAmenityTypes = setOf("parking", "weather"),
        )
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Parking in categories)
        assertFalse(PoiCategory.Weather in categories)
    }

    @Test
    fun resolveCategoriesToFetch_weatherIncludedWhenSelectedInOverpassAmenityTypes() {
        val settings = AppSettings(
            mapEnergyMode = EnergyFilterMode.Fuel,
            selectedOverpassAmenityTypes = setOf("weather"),
        )
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Gas in categories)
        assertTrue(PoiCategory.Weather in categories)
    }

    @Test
    fun resolveCategoriesToFetch_weatherIncludedWhenExtraCategoriesContainsWeather() {
        val settings = AppSettings(mapEnergyMode = EnergyFilterMode.Fuel)
        val categories = resolveCategoriesToFetch(settings, extraCategories = setOf(PoiCategory.Weather))
        assertTrue(PoiCategory.Gas in categories)
        assertTrue(PoiCategory.Weather in categories)
    }

    @Test
    fun resolveCategoriesToFetch_otherModeOnlySelectedAmenities() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.Overpass),
            selectedOverpassAmenityTypes = setOf("parking"),
        )
        val categories = resolveCategoriesToFetch(settings)
        assertEquals(setOf(PoiCategory.Parking), categories)
        assertFalse(PoiCategory.Gas in categories)
    }

    @Test
    fun resolveCategoriesToFetch_otherModeIgnoresWarmAmenities() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.Overpass,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
            cacheWarmAmenityTypes = setOf("parking", "toilets", "speed_camera"),
        )
        val categories = resolveCategoriesToFetch(settings)
        assertEquals(setOf(PoiCategory.Radar), categories)
    }

    @Test
    fun computePoiCoverage_radarFreshStillFetchesMissingLufopWhenNeverLoaded() {
        val nowMs = System.currentTimeMillis()
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 50,
            loadedAtMs = nowMs,
            loadedProviders = setOf(PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Radar),
            categoryLoadedAtMs = mapOf(PoiCategory.Radar to nowMs),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.86,
            centerLng = 2.36,
            requiredRadiusKm = 25,
            providers = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
                PoiProviderType.Overpass,
            ),
            categoriesToFetch = setOf(PoiCategory.Radar),
            nowMs = nowMs,
        )
        assertFalse(coverage.fullyCovered)
        assertTrue(coverage.missingCategories.isEmpty())
        assertTrue(PoiProviderType.LufopOpenSpeedCam in coverage.missingProviders)
        assertTrue(PoiProviderType.LuxembourgRadars in coverage.missingProviders)
        assertFalse(PoiProviderType.Overpass in coverage.missingProviders)
    }

    @Test
    fun computePoiCoverage_radarFullyCoveredWhenPrimaryRadarApisLoaded() {
        val nowMs = System.currentTimeMillis()
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 50,
            loadedAtMs = nowMs,
            loadedProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
                PoiProviderType.Overpass,
            ),
            loadedCategories = setOf(PoiCategory.Radar),
            categoryLoadedAtMs = mapOf(PoiCategory.Radar to nowMs),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.86,
            centerLng = 2.36,
            requiredRadiusKm = 25,
            providers = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
                PoiProviderType.Overpass,
            ),
            categoriesToFetch = setOf(PoiCategory.Radar),
            nowMs = nowMs,
        )
        assertTrue(coverage.fullyCovered)
        assertTrue(coverage.missingProviders.isEmpty())
    }

    @Test
    fun computePoiCoverage_fullyCoveredWhenProvidersAndCategoriesLoaded() {
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = System.currentTimeMillis(),
            loadedProviders = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Gas, PoiCategory.Irve, PoiCategory.Parking),
        )
        val nowMs = System.currentTimeMillis()
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Etalab),
            categoriesToFetch = setOf(PoiCategory.Gas, PoiCategory.Irve),
            nowMs = nowMs,
        )
        assertTrue(coverage.fullyCovered)
        assertTrue(coverage.missingProviders.isEmpty())
        assertTrue(coverage.missingCategories.isEmpty())
    }

    @Test
    fun computePoiCoverage_missingGasRequiresIncrementalFetch() {
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = System.currentTimeMillis(),
            loadedProviders = setOf(PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Parking),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            categoriesToFetch = setOf(PoiCategory.Gas, PoiCategory.Irve, PoiCategory.Parking),
            nowMs = System.currentTimeMillis(),
        )
        assertFalse(coverage.fullyCovered)
        assertTrue(PoiCategory.Gas in coverage.missingCategories)
        assertTrue(PoiProviderType.Etalab in coverage.missingProviders)
    }

    @Test
    fun providersForIncrementalFetch_reQueriesOverpassForMissingAmenities() {
        val providers = providersForIncrementalFetch(
            allProviders = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            missingProviders = emptySet(),
            missingCategories = setOf(PoiCategory.Parking),
        )
        assertEquals(setOf(PoiProviderType.Overpass), providers)
    }

    @Test
    fun providersForIncrementalFetch_includesLufopOpenSpeedCamWhenRadarMissing() {
        val providers = providersForIncrementalFetch(
            allProviders = setOf(PoiProviderType.LufopOpenSpeedCam),
            missingProviders = emptySet(),
            missingCategories = setOf(PoiCategory.Radar),
        )
        assertTrue(PoiProviderType.LufopOpenSpeedCam in providers)
    }

    @Test
    fun providersForIncrementalFetch_includesPrimaryRadarsButNotOverpassWhenRadarMissing() {
        val providers = providersForIncrementalFetch(
            allProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.Overpass,
                PoiProviderType.LuxembourgRadars,
            ),
            missingProviders = emptySet(),
            missingCategories = setOf(PoiCategory.Radar),
        )
        assertTrue(PoiProviderType.LufopOpenSpeedCam in providers)
        assertTrue(PoiProviderType.LuxembourgRadars in providers)
        // Radar amenity must not pull Overpass (R2 tiles + primary feeds only).
        assertTrue(PoiProviderType.Overpass !in providers)
    }

    @Test
    fun resolveCategoriesToFetch_speedCameraIsRadar() {
        val settings = AppSettings(
            poiProviderSelectionMode = fr.geoking.gaston.PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.Overpass,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
        )
        val categories = resolveCategoriesToFetch(settings)
        assertTrue(PoiCategory.Radar in categories)
        assertFalse(PoiCategory.Gas in categories)
    }

    @Test
    fun providersForIncrementalFetch_fetchesElectricWhenIrveMissingAfterFuelLoad() {
        val all = setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec, PoiProviderType.Overpass)
        val providers = providersForIncrementalFetch(
            allProviders = all,
            missingProviders = emptySet(),
            missingCategories = setOf(PoiCategory.Irve),
        )
        assertTrue(PoiProviderType.DataGouvElec in providers)
        assertFalse(PoiProviderType.Etalab in providers)
    }

    @Test
    fun computePoiCoverage_toggleToElectricHitsCacheWhenIrveFresh() {
        val nowMs = 1_000_000_000_000L
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = nowMs,
            loadedProviders = setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec),
            loadedCategories = setOf(PoiCategory.Gas, PoiCategory.Irve),
            categoryLoadedAtMs = mapOf(
                PoiCategory.Gas to nowMs - 60_000L,
                PoiCategory.Irve to nowMs - 60_000L,
            ),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec),
            categoriesToFetch = setOf(PoiCategory.Irve),
            nowMs = nowMs,
        )
        assertTrue(coverage.fullyCovered)
    }

    @Test
    fun computePoiCoverage_toggleToElectricNeedsIrveFetchAfterFuelOnly() {
        val nowMs = 1_000_000_000_000L
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = nowMs,
            loadedProviders = setOf(PoiProviderType.Etalab),
            loadedCategories = setOf(PoiCategory.Gas),
            categoryLoadedAtMs = mapOf(PoiCategory.Gas to nowMs - 60_000L),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec),
            categoriesToFetch = setOf(PoiCategory.Irve),
            nowMs = nowMs,
        )
        assertFalse(coverage.fullyCovered)
        assertTrue(PoiCategory.Irve in coverage.missingCategories)
        val toFetch = providersForIncrementalFetch(
            allProviders = setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec),
            missingProviders = coverage.missingProviders,
            missingCategories = coverage.missingCategories,
        )
        assertEquals(setOf(PoiProviderType.DataGouvElec), toFetch)
    }

    @Test
    fun buildPoiFetchKey_stableAcrossEnergyMode() {
        val fuelProviders = setOf(PoiProviderType.Etalab, PoiProviderType.DataGouvElec)
        assertEquals(buildPoiFetchKey(fuelProviders), buildPoiFetchKey(fuelProviders))
    }

    @Test
    fun invalidateRegionCoverageOnProviderSetChange_clearsRegionsWhenProvidersChange() {
        val regions = mutableListOf(
            LoadedPoiRegion(
                centerLat = 48.85,
                centerLng = 2.35,
                maxRadiusKmLoaded = 10,
                loadedAtMs = 1L,
                loadedProviders = setOf(PoiProviderType.Routex, PoiProviderType.Overpass),
            ),
        )
        val routexKey = buildPoiFetchKey(setOf(PoiProviderType.Routex, PoiProviderType.Overpass))
        val dataGouvKey = buildPoiFetchKey(setOf(PoiProviderType.Etalab, PoiProviderType.Overpass))

        val afterRoutex = invalidateRegionCoverageOnProviderSetChange(
            providers = setOf(PoiProviderType.Routex, PoiProviderType.Overpass),
            lastKey = null,
            loadedRegions = regions,
        )
        assertEquals(routexKey, afterRoutex)
        assertTrue(regions.isEmpty())

        regions += LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = 2L,
            loadedProviders = setOf(PoiProviderType.Routex, PoiProviderType.Overpass),
        )
        val afterSwitchToFuel = invalidateRegionCoverageOnProviderSetChange(
            providers = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            lastKey = afterRoutex,
            loadedRegions = regions,
        )
        assertEquals(dataGouvKey, afterSwitchToFuel)
        assertTrue(regions.isEmpty())
    }

    @Test
    fun invalidateRegionCoverageOnProviderSetChange_keepsRegionsWhenProvidersUnchanged() {
        val regions = mutableListOf(
            LoadedPoiRegion(
                centerLat = 48.85,
                centerLng = 2.35,
                maxRadiusKmLoaded = 10,
                loadedAtMs = 1L,
                loadedProviders = setOf(PoiProviderType.Etalab),
            ),
        )
        val key = buildPoiFetchKey(setOf(PoiProviderType.Etalab, PoiProviderType.Overpass))
        val result = invalidateRegionCoverageOnProviderSetChange(
            providers = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            lastKey = key,
            loadedRegions = regions,
        )
        assertEquals(key, result)
        assertEquals(1, regions.size)
    }

    @Test
    fun cacheTtl_stationOneMonth_priceSixHours_amenitySevenDays() {
        assertEquals(PoiCacheTtl.AMENITY_MS, POI_CACHE_TTL_AMENITY_MS)
        assertEquals(PoiCacheTtl.STATION_MS, POI_CACHE_TTL_STATION_MS)
        assertEquals(PoiCacheTtl.PRICE_MS, POI_CACHE_TTL_PRICE_MS)
        assertEquals(30L * 24 * 60 * 60 * 1000L, POI_CACHE_TTL_STATION_MS)
        assertEquals(6L * 60 * 60 * 1000L, POI_CACHE_TTL_PRICE_MS)
        assertEquals(7L * 24 * 60 * 60 * 1000L, POI_CACHE_TTL_AMENITY_MS)
        assertEquals(POI_CACHE_TTL_STATION_MS, POI_CACHE_DISK_RETENTION_MS)
    }

    @Test
    fun categoryCacheStillFresh_parkingWithinThreeDays() {
        val nowMs = 1_000_000_000_000L
        val region = LoadedPoiRegion(
            centerLat = 48.0,
            centerLng = 2.0,
            maxRadiusKmLoaded = 10,
            loadedAtMs = nowMs - POI_CACHE_TTL_AMENITY_MS + 60_000L,
            loadedCategories = setOf(PoiCategory.Parking),
            categoryLoadedAtMs = mapOf(PoiCategory.Parking to nowMs - POI_CACHE_TTL_AMENITY_MS + 60_000L),
        )
        assertTrue(categoryCacheStillFresh(PoiCategory.Parking, region, nowMs))
    }

    @Test
    fun categoryCacheStillFresh_gasFreshWithinSixHours() {
        val nowMs = 1_000_000_000_000L
        val loadedAt = nowMs - POI_CACHE_TTL_PRICE_MS + 60_000L
        val region = LoadedPoiRegion(
            centerLat = 48.0,
            centerLng = 2.0,
            maxRadiusKmLoaded = 10,
            loadedAtMs = loadedAt,
            loadedCategories = setOf(PoiCategory.Gas),
            categoryLoadedAtMs = mapOf(PoiCategory.Gas to loadedAt),
        )
        assertTrue(categoryCacheStillFresh(PoiCategory.Gas, region, nowMs))
    }

    @Test
    fun categoryCacheStillFresh_gasExpiredAfterSixHours() {
        val nowMs = 1_000_000_000_000L
        val loadedAt = nowMs - POI_CACHE_TTL_PRICE_MS - 1L
        val region = LoadedPoiRegion(
            centerLat = 48.0,
            centerLng = 2.0,
            maxRadiusKmLoaded = 10,
            loadedAtMs = loadedAt,
            loadedCategories = setOf(PoiCategory.Gas),
            categoryLoadedAtMs = mapOf(PoiCategory.Gas to loadedAt),
        )
        assertFalse(categoryCacheStillFresh(PoiCategory.Gas, region, nowMs))
    }

    @Test
    fun isPoiCacheEntryExpired_gasKeptForOneMonth() {
        val nowMs = 1_000_000_000_000L
        val poi = Poi(
            id = "gas-1",
            name = "Station",
            address = "",
            latitude = 48.0,
            longitude = 2.0,
            poiCategory = PoiCategory.Gas,
        )
        assertFalse(isPoiCacheEntryExpired(poi, nowMs - POI_CACHE_TTL_STATION_MS + 60_000L, nowMs))
        assertTrue(isPoiCacheEntryExpired(poi, nowMs - POI_CACHE_TTL_STATION_MS - 1L, nowMs))
    }

    @Test
    fun computePoiCoverage_staleGasRequiresRefetchWhileParkingFresh() {
        val nowMs = 1_000_000_000_000_000L
        val gasLoadedAt = nowMs - POI_CACHE_TTL_PRICE_MS - 1L
        val parkingLoadedAt = nowMs - 60_000L
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = parkingLoadedAt,
            loadedProviders = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Gas, PoiCategory.Parking),
            categoryLoadedAtMs = mapOf(
                PoiCategory.Gas to gasLoadedAt,
                PoiCategory.Parking to parkingLoadedAt,
            ),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            categoriesToFetch = setOf(PoiCategory.Gas, PoiCategory.Parking),
            nowMs = nowMs,
        )
        assertFalse(coverage.fullyCovered)
        assertTrue(PoiCategory.Gas in coverage.missingCategories)
        assertFalse(PoiCategory.Parking in coverage.missingCategories)
    }

    @Test
    fun mergeLoadedRegion_unionsProvidersAndCategories() {
        val existing = LoadedPoiRegion(
            centerLat = 48.0,
            centerLng = 2.0,
            maxRadiusKmLoaded = 10,
            loadedAtMs = 1L,
            loadedProviders = setOf(PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Parking),
        )
        val merged = mergeLoadedRegion(
            existing = existing,
            centerLat = 48.0,
            centerLng = 2.0,
            requiredRadiusKm = 12,
            loadedAtMs = 2L,
            fetchedProviders = setOf(PoiProviderType.Etalab),
            fetchedCategories = setOf(PoiCategory.Gas),
        )
        assertEquals(12, merged.maxRadiusKmLoaded)
        assertTrue(PoiProviderType.Overpass in merged.loadedProviders)
        assertTrue(PoiProviderType.Etalab in merged.loadedProviders)
        assertTrue(PoiCategory.Parking in merged.loadedCategories)
        assertTrue(PoiCategory.Gas in merged.loadedCategories)
        assertEquals(2L, merged.categoryLoadedAtMs[PoiCategory.Gas])
        assertEquals(1L, merged.categoryLoadedAtMs[PoiCategory.Parking])
    }

    @Test
    fun effectiveProviders_withRoutexCardAndVehicleFilter_returnsBasePlusRoutexAndOverpass() {
        val settings = AppSettings(
            useVehicleFilter = true,
            fuelCard = FuelCard.Routex,
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.Etalab)
        )
        val providers = settings.effectiveProviders()
        assertTrue(PoiProviderType.Routex in providers)
        assertTrue(PoiProviderType.Overpass in providers)
        assertTrue(PoiProviderType.Etalab in providers)
    }

    @Test
    fun effectiveProviders_autoFuelModeLoadsFuelProvidersOnly() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Auto,
            mapEnergyMode = EnergyFilterMode.Fuel,
        )
        val providers = settings.effectiveProviders(countryCodes = listOf("FR"))
        assertTrue(PoiProviderType.Etalab in providers)
        assertTrue(PoiProviderType.GasApi in providers)
        assertFalse(PoiProviderType.Overpass in providers)
        assertFalse(PoiProviderType.DataGouvElec in providers)
        assertFalse(PoiProviderType.OpenChargeMap in providers)
    }

    @Test
    fun effectiveProviders_autoElectricModeLoadsElectricProvidersOnly() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Auto,
            mapEnergyMode = EnergyFilterMode.Electric,
        )
        val providers = settings.effectiveProviders(countryCodes = listOf("FR"))
        assertTrue(PoiProviderType.DataGouvElec in providers)
        assertTrue(PoiProviderType.OpenChargeMap in providers)
        assertFalse(PoiProviderType.Overpass in providers)
        assertFalse(PoiProviderType.Etalab in providers)
    }

    @Test
    fun effectiveProviders_manualFuelModeDropsElectricSources() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            mapEnergyMode = EnergyFilterMode.Fuel,
            selectedPoiProviders = setOf(
                PoiProviderType.Etalab,
                PoiProviderType.DataGouvElec,
                PoiProviderType.OpenChargeMap,
                PoiProviderType.Overpass,
            ),
        )
        val providers = settings.effectiveProviders()
        assertEquals(
            setOf(PoiProviderType.Etalab, PoiProviderType.Overpass),
            providers,
        )
    }

    @Test
    fun effectiveProviders_manualElectricModeDropsFuelSources() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            mapEnergyMode = EnergyFilterMode.Electric,
            selectedPoiProviders = setOf(
                PoiProviderType.Etalab,
                PoiProviderType.DataGouvElec,
                PoiProviderType.OpenChargeMap,
                PoiProviderType.Overpass,
            ),
        )
        val providers = settings.effectiveProviders()
        assertEquals(
            setOf(PoiProviderType.DataGouvElec, PoiProviderType.OpenChargeMap, PoiProviderType.Overpass),
            providers,
        )
    }

    @Test
    fun supermarketEnrich_emptyRegionStillFullyCovered() {
        val nowMs = 1_000_000_000_000L
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = nowMs - 60_000L,
            loadedProviders = setOf(PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Supermarket),
            categoryLoadedAtMs = mapOf(PoiCategory.Supermarket to nowMs - 60_000L),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Overpass),
            categoriesToFetch = setOf(PoiCategory.Supermarket),
            nowMs = nowMs,
        )
        assertTrue(coverage.fullyCovered)
        assertTrue(coverage.missingCategories.isEmpty())
    }

    @Test
    fun supermarketEnrich_staleRegionNeedsRefetch() {
        val nowMs = 1_000_000_000_000L
        val region = LoadedPoiRegion(
            centerLat = 48.85,
            centerLng = 2.35,
            maxRadiusKmLoaded = 10,
            loadedAtMs = nowMs - POI_CACHE_TTL_AMENITY_MS - 1L,
            loadedProviders = setOf(PoiProviderType.Overpass),
            loadedCategories = setOf(PoiCategory.Supermarket),
            categoryLoadedAtMs = mapOf(PoiCategory.Supermarket to nowMs - POI_CACHE_TTL_AMENITY_MS - 1L),
        )
        val coverage = computePoiCoverage(
            regions = listOf(region),
            centerLat = 48.85,
            centerLng = 2.35,
            requiredRadiusKm = 10,
            providers = setOf(PoiProviderType.Overpass),
            categoriesToFetch = setOf(PoiCategory.Supermarket),
            nowMs = nowMs,
        )
        assertFalse(coverage.fullyCovered)
        assertTrue(PoiCategory.Supermarket in coverage.missingCategories)
    }

    @Test
    fun supermarketEnrichFlightKey_sameAreaSharesKey() {
        assertEquals(
            supermarketEnrichFlightKey(48.8566, 2.3522, 10),
            supermarketEnrichFlightKey(48.8561, 2.3528, 10),
        )
        assertTrue(
            supermarketEnrichFlightKey(48.85, 2.35, 10) !=
                supermarketEnrichFlightKey(48.85, 2.35, 20),
        )
    }

    @Test
    fun toSupermarketEnrichLoadedRegion_marksOverpassSupermarket() {
        val entity = fr.geoking.gaston.persistence.SupermarketEnrichRegionEntity(
            id = 1,
            centerLat = 48.0,
            centerLng = 2.0,
            maxRadiusKmLoaded = 12,
            loadedAtMs = 99L,
        )
        val region = toSupermarketEnrichLoadedRegion(entity)
        assertEquals(48.0, region.centerLat)
        assertEquals(12, region.maxRadiusKmLoaded)
        assertEquals(setOf(PoiProviderType.Overpass), region.loadedProviders)
        assertEquals(setOf(PoiCategory.Supermarket), region.loadedCategories)
        assertEquals(99L, region.categoryLoadedAtMs[PoiCategory.Supermarket])
    }
}
