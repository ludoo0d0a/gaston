package fr.geoking.gaston.radar

import fr.geoking.gaston.aac.RadarCorridorOverlay
import fr.geoking.gaston.aac.RadarRoadCorridorCalculator
import fr.geoking.gaston.ui.map.maplibre.MapLibreOverlaySync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phone Carte: when Zone de danger is on, approach paths become drawable corridor
 * overlays — and MapLibre only paints them after the basemap style has loaded.
 */
class PhoneRadarCorridorTriggerTest {

    @Test
    fun trigger_requiresRadarAmenity_andStyleReady() {
        val amenityOn = true
        val draw = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
            radarAmenitySelected = amenityOn,
            radarEnabled = true,
        )
        assertTrue(draw)
        // Before first setStyle completes, LibreMap must not call syncRadarRoadCorridorLayer.
        assertFalse(MapLibreOverlaySync.shouldApplyOverlays(styleEpoch = 0))
        assertTrue(MapLibreOverlaySync.shouldApplyOverlays(styleEpoch = 1))
    }

    @Test
    fun trigger_offWhenAmenityDeselected_evenIfStyleReady() {
        val draw = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
            radarAmenitySelected = false,
            radarEnabled = true,
        )
        assertFalse(draw)
        // Rings would be cleared / empty list passed to the layer.
        val ringsForLayer = if (draw) sampleOverlays() else emptyList()
        assertTrue(ringsForLayer.isEmpty())
    }

    @Test
    fun generation_approachPathsBecomeClosedPhoneOverlays() {
        val south = listOf(48.840 to 2.35, 48.845 to 2.35, 48.850 to 2.35)
        val north = listOf(48.860 to 2.35, 48.855 to 2.35, 48.850 to 2.35)
        val rings = RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(listOf(south, north))
        val overlays = rings.map { RadarCorridorOverlay(points = it, synthetic = false) }

        assertEquals(2, overlays.size)
        overlays.forEach { overlay ->
            // MapLibreSharedHelper / Google Polygon require ≥ 4 ring vertices.
            assertTrue(overlay.points.size >= 4)
            assertEquals(overlay.points.first(), overlay.points.last())
            assertFalse(overlay.synthetic)
        }

        val draw = RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
            radarAmenitySelected = true,
            radarEnabled = true,
        )
        val styleReady = MapLibreOverlaySync.shouldApplyOverlays(1)
        assertTrue(draw && styleReady)
        assertEquals(overlays, if (draw) overlays else emptyList())
    }

    @Test
    fun styleReload_forcesCorridorResync() {
        // Double setStyle / theme change bumps epoch; overlays must be re-uploaded.
        assertTrue(
            MapLibreOverlaySync.needsResyncAfterStyleLoad(
                styleEpoch = 2,
                previousSyncedEpoch = 1,
            ),
        )
    }

    private fun sampleOverlays(): List<RadarCorridorOverlay> {
        val path = listOf(48.840 to 2.35, 48.845 to 2.35, 48.850 to 2.35)
        val rings = RadarRoadCorridorCalculator.corridorRingsFromApproachPaths(listOf(path))
        return rings.map { RadarCorridorOverlay(points = it, synthetic = false) }
    }
}
