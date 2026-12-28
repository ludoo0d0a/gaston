package fr.geoking.gaston.ui.map.maplibre

import fr.geoking.gaston.aac.RadarCorridorOverlay
import fr.geoking.gaston.aac.RadarRoadCorridorCalculator
import fr.geoking.gaston.radar.RadarMapOverlayPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone MapLibre corridor pipeline: amenity gate + style epoch + drawable rings.
 * (Does not touch the MapLibre native SDK — validates the policy / payload contract.)
 */
class MapLibreCorridorLayerSyncTest {

    @Test
    fun ringsForLayer_emptyWhenAmenityOff_evenIfStoreHasRings() {
        val storeRings = sampleOverlays()
        assertTrue(storeRings.isNotEmpty())
        val draw = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
            radarAmenitySelected = false,
            radarEnabled = true,
        )
        val ringsForLayer = if (draw) storeRings else emptyList()
        assertTrue(ringsForLayer.isEmpty())
    }

    @Test
    fun ringsForLayer_passThroughWhenAmenityOnAndStyleReady() {
        val storeRings = sampleOverlays()
        val draw = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
            radarAmenitySelected = true,
            radarEnabled = true,
        )
        assertTrue(draw)
        assertTrue(MapLibreOverlaySync.shouldApplyOverlays(styleEpoch = 1))
        val ringsForLayer = if (draw) storeRings else emptyList()
        assertEquals(storeRings.size, ringsForLayer.size)
        ringsForLayer.forEach { overlay ->
            assertTrue(overlay.points.size >= 4)
            assertEquals(overlay.points.first(), overlay.points.last())
        }
    }

    @Test
    fun styleEpochZero_blocksLayerApply() {
        assertFalse(MapLibreOverlaySync.shouldApplyOverlays(0))
        // LibreMap must not call syncRadarRoadCorridorLayer until onStyleLoaded bumps epoch.
        val wouldSync = MapLibreOverlaySync.shouldApplyOverlays(0) &&
            RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(true, true)
        assertFalse(wouldSync)
    }

    private fun sampleOverlays(): List<RadarCorridorOverlay> {
        val path = listOf(48.840 to 2.35, 48.845 to 2.35, 48.850 to 2.35)
        return RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(listOf(path))
            .map { RadarCorridorOverlay(points = it, synthetic = false) }
    }
}
