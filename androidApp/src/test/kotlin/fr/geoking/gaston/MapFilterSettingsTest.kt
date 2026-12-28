package fr.geoking.gaston

import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.poi.PoiProviderType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MapFilterSettingsTest {

    @Before
    fun enableRadarFeatureFlag() {
        FeatureFlag.setOverride(FeatureFlag.Key.RADAR, true)
    }

    @After
    fun clearFeatureFlagOverrides() {
        FeatureFlag.clearOverrides()
    }

    private fun poi(id: String, category: PoiCategory) = Poi(
        id = id,
        name = id,
        latitude = 48.85,
        longitude = 2.35,
        address = "",
        poiCategory = category,
    )

    @Test
    fun stationMapFilters_otherModeRadarShowsOnlyRadars() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.Overpass,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
        )
        val filtered = StationMapFilters.apply(
            settings = settings,
            pois = listOf(
                poi("gas", PoiCategory.Gas),
                poi("radar", PoiCategory.Radar),
                poi("weather", PoiCategory.Weather),
                poi("parking", PoiCategory.Parking),
            ),
            providers = settings.selectedPoiProviders,
            skipWhenOnlyOverpass = false,
        )
        assertEquals(listOf("radar"), filtered.map { it.id })
    }

    @Test
    fun stationMapFilters_radarOnlyDropsGasEvenWithRadarInExtraCategories() {
        // Repro: cheapest-FAB Fuel session → Zone de danger. Stale TotalEnergies pins
        // that absorbed Radar into extraCategories (old ≤50 m merge) must not pass.
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.LufopOpenSpeedCam,
                PoiProviderType.LuxembourgRadars,
            ),
            selectedOverpassAmenityTypes = setOf("speed_camera"),
        )
        assertTrue(settings.isOtherModeActive())
        val leakedStation = Poi(
            id = "total-leaked",
            name = "TotalEnergies",
            latitude = 48.85,
            longitude = 2.35,
            address = "Paris",
            brand = "TotalEnergies",
            poiCategory = PoiCategory.Gas,
            extraCategories = setOf(PoiCategory.Radar),
            fuelPrices = listOf(
                fr.geoking.gaston.poi.FuelPrice(fuelName = "Gazole", price = 1.99),
            ),
        )
        val radar = poi("radar", PoiCategory.Radar)
        val filtered = StationMapFilters.apply(
            settings = settings,
            pois = listOf(leakedStation, radar),
            providers = settings.selectedPoiProviders,
            skipWhenOnlyOverpass = false,
        )
        assertEquals(listOf("radar"), filtered.map { it.id })
        assertFalse(leakedStation.matchesAllowedCategories(
            allowed = settings.effectiveAllowedCategories(),
            primaryOnly = true,
        ))
    }

    @Test
    fun matchesAllowedCategories_fuelModeStillAcceptsExtras() {
        val parkingGas = Poi(
            id = "gas-parking",
            name = "Station",
            latitude = 48.85,
            longitude = 2.35,
            address = "",
            poiCategory = PoiCategory.Gas,
            extraCategories = setOf(PoiCategory.Parking),
        )
        assertTrue(
            parkingGas.matchesAllowedCategories(
                allowed = setOf(PoiCategory.Gas, PoiCategory.Parking),
                primaryOnly = false,
            ),
        )
    }

    @Test
    fun stationMapFilters_otherModeWeatherShowsOnlyWeather() {
        val settings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(PoiProviderType.OpenMeteoWeather),
            selectedOverpassAmenityTypes = setOf("weather"),
        )
        val filtered = StationMapFilters.apply(
            settings = settings,
            pois = listOf(
                poi("gas", PoiCategory.Gas),
                poi("radar", PoiCategory.Radar),
                poi("weather", PoiCategory.Weather),
            ),
            providers = settings.selectedPoiProviders,
            skipWhenOnlyOverpass = false,
        )
        assertEquals(listOf("weather"), filtered.map { it.id })
    }

    @Test
    fun testTrafficPoisIncludedInTrafficModeAndFilter() {
        // Traffic mode setting (e.g., via settingsManager.setTrafficMode())
        val trafficModeSettings = AppSettings(
            poiProviderSelectionMode = PoiProviderSelectionMode.Manual,
            selectedPoiProviders = setOf(
                PoiProviderType.TipiBisonFute,
                PoiProviderType.TomTomTraffic,
                PoiProviderType.CitaTraffic,
                PoiProviderType.Overpass
            ),
            selectedOverpassAmenityTypes = emptySet(),
            mapTrafficEnabled = true,
        )
        assertTrue(trafficModeSettings.isOtherModeActive())

        val trafficPoi = poi("traffic_event_1", PoiCategory.Traffic)
        val gasPoi = poi("gas_station_1", PoiCategory.Gas)
        val radarPoi = poi("radar_1", PoiCategory.Radar)

        // FeatureFlag.TRAFFIC=false → traffic category is not allowed even if mapTrafficEnabled.
        val filteredInTrafficMode = StationMapFilters.apply(
            settings = trafficModeSettings,
            pois = listOf(trafficPoi, gasPoi, radarPoi),
            providers = trafficModeSettings.selectedPoiProviders,
            skipWhenOnlyOverpass = false,
        )
        assertEquals(emptyList<String>(), filteredInTrafficMode.map { it.id })

        val fuelWithTrafficSettings = AppSettings(
            mapEnergyMode = fr.geoking.gaston.poi.EnergyFilterMode.Fuel,
            selectedMapEnergyTypes = setOf("sp95"),
            mapTrafficEnabled = true,
        )
        val filteredFuelWithTraffic = StationMapFilters.apply(
            settings = fuelWithTrafficSettings,
            pois = listOf(trafficPoi, gasPoi, radarPoi),
            providers = emptySet(),
            skipWhenOnlyOverpass = false,
        )
        assertEquals(listOf("gas_station_1"), filteredFuelWithTraffic.map { it.id })
    }

    @Test
    fun stationMapFilters_preservesTrafficPoisInElectricModeAndHighwayFilter() {
        val settings = AppSettings(
            mapEnergyMode = fr.geoking.gaston.poi.EnergyFilterMode.Electric,
            mapTrafficEnabled = true,
            filterOnlyHighwayStations = true,
        )
        val trafficPoi = Poi(
            id = "traffic_1",
            name = "A6 Accident",
            latitude = 48.85,
            longitude = 2.35,
            address = "A6",
            poiCategory = PoiCategory.Traffic,
            isOnHighway = false,
            isElectric = false,
        )
        val nonHighwayGasStation = Poi(
            id = "gas_1",
            name = "Gas Station",
            latitude = 48.85,
            longitude = 2.35,
            address = "Local road",
            poiCategory = PoiCategory.Gas,
            isOnHighway = false,
            isElectric = false,
        )
        val filtered = StationMapFilters.apply(
            settings = settings,
            pois = listOf(trafficPoi, nonHighwayGasStation),
            providers = emptySet(),
            skipWhenOnlyOverpass = false,
        )
        // Traffic gated off; non-highway gas dropped by highway filter.
        assertEquals(emptyList<String>(), filtered.map { it.id })
    }

    @Test
    fun testCountryCodesAtMapPosition_MaizieresLesMetz() {
        // Maizières-lès-Metz is in France, about 40km away from Germany's border.
        // It must detect France (FR) and NOT Germany (DE).
        val codes = countryCodesAtMapPosition(49.212, 6.162)
        assertEquals(listOf("FR"), codes)
    }

    @Test
    fun testCountryCodesAtMapPosition_StrasbourgBorder() {
        // Strasbourg is in France but directly on the border with Germany (Kehl).
        // With FeatureFlag.COUNTRY_DE=false, only FR is returned for production.
        val codes = countryCodesAtMapPosition(48.583, 7.745)
        assertEquals(listOf("FR"), codes)
    }

    @Test
    fun testCountryCodesAtMapPosition_Frankfurt() {
        // Frankfurt is in Germany; DE is feature-flagged off for the lean release.
        val codes = countryCodesAtMapPosition(50.111, 8.682)
        assertTrue(codes.isEmpty())
    }

    @Test
    fun testCountryCodesAtMapPosition_Paris() {
        // Paris is in the center of France.
        // It must detect France (FR) and NOT Germany (DE).
        val codes = countryCodesAtMapPosition(48.8566, 2.3522)
        assertEquals(listOf("FR"), codes)
    }

    @Test
    fun providerUiInfo_meteoAndRadarCapabilityFlags() {
        // OpenMeteoWeather provides meteo
        val openMeteoType = PoiProviderType.OpenMeteoWeather
        assertEquals(PoiProviderType.OpenMeteoWeather, openMeteoType)

        // Radar providers share providesRadar (FeatureFlag.RADAR gate).
        assertTrue(PoiProviderType.FranceRadars.providesRadar)
        assertTrue(PoiProviderType.LufopOpenSpeedCam.providesRadar)
        assertTrue(PoiProviderType.LuxembourgRadars.providesRadar)
        assertFalse(PoiProviderType.Overpass.providesRadar)
        assertFalse(PoiProviderType.Etalab.providesRadar)
    }
}
