package fr.geoking.gaston.ui.map.maplibre

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import fr.geoking.gaston.poi.FuelPrice
import fr.geoking.gaston.poi.Poi
import fr.geoking.gaston.poi.PoiCategory
import fr.geoking.gaston.ui.map.PoiMarkerHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapLibrePoiLayerPayloadTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PoiMarkerHelper.clearCache()
    }

    @Test
    fun `buildPoiLayerPayload dedupes identical visual icons across many POIs`() {
        val pois = (1..40).map { i ->
            Poi(
                id = "poi-$i",
                name = "Station $i",
                address = "Addr $i",
                latitude = 48.85 + i * 0.001,
                longitude = 2.35 + i * 0.001,
                fuelPrices = listOf(FuelPrice("sp95", 1.85)),
                poiCategory = PoiCategory.Gas,
            )
        }

        val payload = MapLibreSharedHelper.buildPoiLayerPayload(
            context = context,
            pois = pois,
            selectedPoiId = null,
            availabilityByPoiId = emptyMap(),
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizeProvider = { _, _ -> 120 },
            includeLegacyDangerZones = false,
        )

        assertEquals(40, payload.featureCollection.features()?.size)
        // All pins share the same price/brand visual → one style image, not one per POI.
        assertEquals(1, payload.imagesToAdd.size)
        assertEquals(1, payload.referencedImageKeys.size)
        assertTrue(payload.contentSignature.isNotEmpty())
        val iconKeys = payload.featureCollection.features().orEmpty().map {
            it.getStringProperty(MapLibreSharedHelper.POI_ICON_PROPERTY)
        }.toSet()
        assertEquals(1, iconKeys.size)
        assertEquals(payload.imagesToAdd.first().first, iconKeys.single())
        assertEquals(payload.referencedImageKeys, iconKeys)
    }

    @Test
    fun `buildPoiLayerPayload contentSignature stable for identical visual set`() {
        val pois = (1..5).map { i ->
            Poi(
                id = "poi-$i",
                name = "Station $i",
                address = "",
                latitude = 48.85 + i * 0.001,
                longitude = 2.35 + i * 0.001,
                fuelPrices = listOf(FuelPrice("sp95", 1.85)),
                poiCategory = PoiCategory.Gas,
            )
        }
        val a = MapLibreSharedHelper.buildPoiLayerPayload(
            context = context,
            pois = pois,
            selectedPoiId = null,
            availabilityByPoiId = emptyMap(),
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizeProvider = { _, _ -> 120 },
            includeLegacyDangerZones = false,
        )
        val b = MapLibreSharedHelper.buildPoiLayerPayload(
            context = context,
            pois = pois,
            selectedPoiId = null,
            availabilityByPoiId = emptyMap(),
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizeProvider = { _, _ -> 120 },
            includeLegacyDangerZones = false,
        )
        assertEquals(a.contentSignature, b.contentSignature)
        assertEquals(a.referencedImageKeys, b.referencedImageKeys)
    }

    @Test
    fun `buildPoiLayerPayload keeps distinct icons when prices differ`() {
        val pois = listOf(
            Poi(
                id = "cheap",
                name = "Cheap",
                address = "",
                latitude = 48.85,
                longitude = 2.35,
                fuelPrices = listOf(FuelPrice("sp95", 1.50)),
                poiCategory = PoiCategory.Gas,
            ),
            Poi(
                id = "pricey",
                name = "Pricey",
                address = "",
                latitude = 48.86,
                longitude = 2.36,
                fuelPrices = listOf(FuelPrice("sp95", 2.10)),
                poiCategory = PoiCategory.Gas,
            ),
        )

        val payload = MapLibreSharedHelper.buildPoiLayerPayload(
            context = context,
            pois = pois,
            selectedPoiId = null,
            availabilityByPoiId = emptyMap(),
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizeProvider = { _, _ -> 120 },
            includeLegacyDangerZones = false,
        )

        assertEquals(2, payload.imagesToAdd.size)
        assertEquals(2, payload.featureCollection.features()?.size)
        val iconKeys = payload.featureCollection.features().orEmpty().map {
            it.getStringProperty(MapLibreSharedHelper.POI_ICON_PROPERTY)
        }.toSet()
        assertEquals(2, iconKeys.size)
    }

    @Test
    fun `buildPoiLayerPayload marks selected pin with a distinct icon key`() {
        val pois = listOf(
            Poi(
                id = "a",
                name = "A",
                address = "",
                latitude = 48.85,
                longitude = 2.35,
                fuelPrices = listOf(FuelPrice("sp95", 1.85)),
                poiCategory = PoiCategory.Gas,
            ),
            Poi(
                id = "b",
                name = "B",
                address = "",
                latitude = 48.86,
                longitude = 2.36,
                fuelPrices = listOf(FuelPrice("sp95", 1.85)),
                poiCategory = PoiCategory.Gas,
            ),
        )

        val payload = MapLibreSharedHelper.buildPoiLayerPayload(
            context = context,
            pois = pois,
            selectedPoiId = "a",
            availabilityByPoiId = emptyMap(),
            effectiveEnergyTypes = setOf("sp95"),
            effectivePowerLevels = emptySet(),
            sizeProvider = { _, isSelected -> if (isSelected) 150 else 120 },
            includeLegacyDangerZones = false,
        )

        assertTrue(payload.imagesToAdd.size >= 2)
        val byId = payload.featureCollection.features().orEmpty().associateBy {
            it.getStringProperty(MapLibreSharedHelper.POI_ID_PROPERTY)
        }
        assertTrue(
            byId.getValue("a").getStringProperty(MapLibreSharedHelper.POI_ICON_PROPERTY) !=
                byId.getValue("b").getStringProperty(MapLibreSharedHelper.POI_ICON_PROPERTY)
        )
    }
}
