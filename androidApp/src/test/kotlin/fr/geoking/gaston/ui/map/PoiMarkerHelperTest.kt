package fr.geoking.gaston.ui.map

import androidx.compose.ui.graphics.toArgb
import fr.geoking.gaston.api.belib.StationAvailabilitySummary
import fr.geoking.gaston.poi.FuelPrice
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PoiMarkerHelperTest {

    @Test
    fun `getPoiLabel returns price for Gas station even when no fuel filters are selected`() {
        val poi = Poi(
            id = "1",
            name = "Station 1",
            address = "Address 1",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("Gazole", 1.80), FuelPrice("SP98", 1.95))
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, emptySet(), emptySet())
        assertEquals("€1.800", label)
    }

    @Test
    fun `getPoiLabel returns price for Gas station when fuel filter matches`() {
        val poi = Poi(
            id = "1",
            name = "Station 1",
            address = "Address 1",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("sp95", 1.50))
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, setOf("sp95"), emptySet())
        assertEquals("€1.500", label)
    }

    @Test
    fun `getPoiLabel returns price for SP95 E10 when sp95_e10 filter is selected`() {
        val poi = Poi(
            id = "1",
            name = "Station 1",
            address = "Address 1",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("E10", 1.65))
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, setOf("sp95_e10"), emptySet())
        assertEquals("€1.650", label)
    }

    @Test
    fun `getPoiLabel returns the lowest price among matching fuel filters`() {
        val poi = Poi(
            id = "1",
            name = "Station 1",
            address = "Address 1",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("Gazole", 1.80), FuelPrice("sp95", 1.70))
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, setOf("gazole", "sp95"), emptySet())
        assertEquals("€1.700", label)
    }

    @Test
    fun `getPoiLabel returns cross icon when selected fuel is out of stock`() {
        val poi = Poi(
            id = "1",
            name = "Station 1",
            address = "Address 1",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("Gazole", 1.60, outOfStock = true, shortageType = "temporaire"))
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, setOf("gazole"), emptySet())
        assertEquals("❌", label)
    }

    @Test
    fun `getPoiLabel ignores out of stock fuel prices`() {
        val poi = Poi(
            id = "1",
            name = "Station 1",
            address = "Address 1",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("Gazole", 1.60, outOfStock = true), FuelPrice("sp95", 1.70))
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, setOf("gazole", "sp95"), emptySet())
        assertEquals("€1.700", label)
    }

    @Test
    fun `getPoiLabel returns null for IRVE station when no electric filters are selected`() {
        val poi = Poi(
            id = "2",
            name = "Charger 1",
            address = "Address 2",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            powerKw = 50.0
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, emptySet(), emptySet())
        assertNull("Label should be null when no electric filter is selected", label)
    }

    @Test
    fun `getPoiLabel returns power for IRVE station when electric filter matches`() {
        val poi = Poi(
            id = "2",
            name = "Charger 1",
            address = "Address 2",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            powerKw = 50.0
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, setOf("electric"), emptySet())
        assertEquals("50kW", label)
    }

    @Test
    fun `getPoiLabel returns power for IRVE station when power filter matches`() {
        val poi = Poi(
            id = "2",
            name = "Charger 1",
            address = "Address 2",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            powerKw = 50.0
        )
        val label = PoiMarkerHelper.getPoiLabel(poi, emptySet(), setOf(50))
        assertEquals("50kW", label)
    }

    @Test
    fun `getPoiLabel for hybrid station follows filter priorities`() {
        val hybridPoi = Poi(
            id = "3",
            name = "Hybrid 1",
            address = "Address 3",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            powerKw = 50.0,
            fuelPrices = listOf(FuelPrice("sp95", 1.50))
        )

        // No filters -> fuel price (Priority 1) - UPDATED BEHAVIOR
        assertEquals("€1.500", PoiMarkerHelper.getPoiLabel(hybridPoi, emptySet(), emptySet()))

        // Only fuel filter -> fuel price
        assertEquals("€1.500", PoiMarkerHelper.getPoiLabel(hybridPoi, setOf("sp95"), emptySet()))

        // Only electric filter -> power (never fuel price)
        assertEquals("50kW", PoiMarkerHelper.getPoiLabel(hybridPoi, setOf("electric"), emptySet()))

        // Both filters -> fuel price (Priority 1)
        assertEquals("€1.500", PoiMarkerHelper.getPoiLabel(hybridPoi, setOf("sp95", "electric"), emptySet()))
    }

    @Test
    fun `getPoiLabel for hybrid station in Electric selector mode returns electric power and no fuel price`() {
        val hybridPoiWithoutPower = Poi(
            id = "3b",
            name = "PowerDot - Station U - Algrange",
            address = "Super U Algrange",
            latitude = 49.35,
            longitude = 6.05,
            isElectric = true,
            powerKw = null,
            fuelPrices = listOf(FuelPrice("gazole", 1.85), FuelPrice("sp95", 1.90))
        )

        val hybridPoiWithPower = Poi(
            id = "3c",
            name = "PowerDot - Station U - Algrange",
            address = "Super U Algrange",
            latitude = 49.35,
            longitude = 6.05,
            isElectric = true,
            powerKw = 150.0,
            fuelPrices = listOf(FuelPrice("gazole", 1.85), FuelPrice("sp95", 1.90))
        )

        // Electric-only mode with power -> shows power (150kW)
        assertEquals("150kW", PoiMarkerHelper.getPoiLabel(hybridPoiWithPower, setOf("electric"), emptySet()))

        // Electric-only mode without power -> returns null (no label / no fuel price)
        assertNull(PoiMarkerHelper.getPoiLabel(hybridPoiWithoutPower, setOf("electric"), emptySet()))
    }

    @Test
    fun `getPoiColor returns correct color for IRVE station`() {
        val evPoi = Poi(
            id = "4",
            name = "EV 1",
            address = "Address 4",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            powerKw = 150.0
        )

        val color = PoiMarkerHelper.getPoiColor(evPoi, PoiCategory.Irve, setOf("electric"), emptySet())
        val expected = fr.geoking.gaston.ui.ColorHelper.getPowerColor(150.0)
        assertEquals(expected, androidx.compose.ui.graphics.Color(color))
    }

    @Test
    fun `chantier radar without VMA uses chantier label and yellow fill`() {
        val poi = Poi(
            id = "c1",
            name = "Zone de danger FR Chantier",
            address = "",
            latitude = 0.0,
            longitude = 0.0,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
            rawSourceData = mapOf("type" to "154", "vma" to "NA"),
        )
        assertTrue(PoiMarkerHelper.isChantierRadar(poi))
        assertEquals(PoiMarkerHelper.LABEL_CHANTIER, PoiMarkerHelper.getPoiLabel(poi, emptySet(), emptySet()))
        assertEquals(
            fr.geoking.gaston.ui.ColorHelper.ColorChantier.toArgb(),
            PoiMarkerHelper.radarLabelFillColorArgb(poi),
        )
    }

    @Test
    fun `chantier radar with VMA keeps speed label on chantier color`() {
        val poi = Poi(
            id = "c2",
            name = "Zone de danger FR Chantier 70",
            address = "",
            latitude = 0.0,
            longitude = 0.0,
            poiCategory = PoiCategory.Radar,
            source = "LufopOpenSpeedCam",
            rawSourceData = mapOf("type" to "154", "vma" to "70"),
        )
        assertEquals("70", PoiMarkerHelper.getPoiLabel(poi, emptySet(), emptySet()))
        assertEquals(
            fr.geoking.gaston.ui.ColorHelper.ColorChantier.toArgb(),
            PoiMarkerHelper.radarLabelFillColorArgb(poi),
        )
    }

    @Test
    fun `getMarkerBitmap generates bitmap with correct width`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val poi = Poi(
            id = "test_bitmap_1",
            name = "Test Gas Station",
            address = "123 Street",
            latitude = 48.8566,
            longitude = 2.3522,
            fuelPrices = listOf(FuelPrice("sp95", 1.85))
        )

        val bitmap = PoiMarkerHelper.getMarkerBitmap(
            context = context,
            poi = poi,
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizePx = 120
        )

        assertNotNull(bitmap)
        assertEquals(120, bitmap.width)
        assertTrue(bitmap.height >= 120)
    }

    @Test
    fun `markerImageKey is shared for identical looking gas pins`() {
        val a = Poi(
            id = "station-a",
            name = "Independent A",
            address = "Rue A",
            latitude = 48.85,
            longitude = 2.35,
            fuelPrices = listOf(FuelPrice("sp95", 1.85)),
            poiCategory = PoiCategory.Gas,
        )
        val b = Poi(
            id = "station-b",
            name = "Independent B",
            address = "Rue B",
            latitude = 48.86,
            longitude = 2.36,
            fuelPrices = listOf(FuelPrice("sp95", 1.85)),
            poiCategory = PoiCategory.Gas,
        )
        val keyA = PoiMarkerHelper.markerImageKey(a, setOf("sp95"), emptySet(), sizePx = 120)
        val keyB = PoiMarkerHelper.markerImageKey(b, setOf("sp95"), emptySet(), sizePx = 120)
        assertEquals(keyA, keyB)
        assertFalse(keyA.contains("station-a"))
        assertFalse(keyA.contains("station-b"))
    }

    @Test
    fun `markerImageKey differs when price label differs`() {
        val cheap = Poi(
            id = "cheap",
            name = "Cheap",
            address = "",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("sp95", 1.50)),
            poiCategory = PoiCategory.Gas,
        )
        val expensive = Poi(
            id = "expensive",
            name = "Expensive",
            address = "",
            latitude = 0.0,
            longitude = 0.0,
            fuelPrices = listOf(FuelPrice("sp95", 2.10)),
            poiCategory = PoiCategory.Gas,
        )
        val keyCheap = PoiMarkerHelper.markerImageKey(cheap, setOf("sp95"), emptySet(), sizePx = 120)
        val keyExpensive = PoiMarkerHelper.markerImageKey(expensive, setOf("sp95"), emptySet(), sizePx = 120)
        assertTrue(keyCheap != keyExpensive)
    }

    @Test
    fun `getMarkerBitmap reuses same instance for identical visuals`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PoiMarkerHelper.clearCache()
        val a = Poi(
            id = "reuse-a",
            name = "A",
            address = "",
            latitude = 48.85,
            longitude = 2.35,
            fuelPrices = listOf(FuelPrice("sp95", 1.85)),
            poiCategory = PoiCategory.Gas,
        )
        val b = Poi(
            id = "reuse-b",
            name = "B",
            address = "",
            latitude = 48.86,
            longitude = 2.36,
            fuelPrices = listOf(FuelPrice("sp95", 1.85)),
            poiCategory = PoiCategory.Gas,
        )
        val bitmapA = PoiMarkerHelper.getMarkerBitmap(
            context = context,
            poi = a,
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizePx = 120,
        )
        val bitmapB = PoiMarkerHelper.getMarkerBitmap(
            context = context,
            poi = b,
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizePx = 120,
        )
        assertTrue(bitmapA === bitmapB)
    }

    @Test
    fun `availability bars only when electric filter is active on a charging station`() {
        val summary = StationAvailabilitySummary(availableCount = 2, totalCount = 4)
        val evPoi = Poi(
            id = "ev-1",
            name = "Charger",
            address = "Street",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            poiCategory = PoiCategory.Irve,
        )
        val hybridPoi = Poi(
            id = "hyb-1",
            name = "Hybrid",
            address = "Street",
            latitude = 0.0,
            longitude = 0.0,
            isElectric = true,
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("sp95", 1.70)),
        )
        val gasPoi = Poi(
            id = "gas-1",
            name = "Gas",
            address = "Street",
            latitude = 0.0,
            longitude = 0.0,
            poiCategory = PoiCategory.Gas,
            fuelPrices = listOf(FuelPrice("sp95", 1.70)),
        )

        assertTrue(PoiMarkerHelper.shouldShowAvailabilityBars(evPoi, setOf("electric"), summary))
        assertTrue(PoiMarkerHelper.shouldShowAvailabilityBars(hybridPoi, setOf("electric", "sp95"), summary))
        assertFalse(PoiMarkerHelper.shouldShowAvailabilityBars(hybridPoi, setOf("sp95"), summary))
        assertFalse(PoiMarkerHelper.shouldShowAvailabilityBars(evPoi, setOf("sp95"), summary))
        assertFalse(PoiMarkerHelper.shouldShowAvailabilityBars(gasPoi, setOf("electric"), summary))
        assertFalse(PoiMarkerHelper.shouldShowAvailabilityBars(evPoi, setOf("electric"), null))
    }
}
