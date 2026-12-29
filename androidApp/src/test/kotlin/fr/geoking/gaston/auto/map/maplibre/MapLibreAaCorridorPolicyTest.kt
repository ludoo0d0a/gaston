package fr.geoking.gaston.auto.map.maplibre

import fr.geoking.gaston.radar.RadarMapOverlayPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * VirtualDisplay AA must reuse the shared corridor policy (no circles, no Overpass,
 * no local corridor computation) — same gate as phone / Snapshotter / Mapsforge.
 */
class MapLibreAaCorridorPolicyTest {

    @Test
    fun corridorsDrawnOnlyWhenRadarAmenitySelected() {
        assertTrue(RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(radarAmenitySelected = true, radarEnabled = true))
        assertFalse(RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(radarAmenitySelected = false, radarEnabled = true))
    }

    @Test
    fun neverBuildCorridorsFromOverpassOrLegacySectors() {
        assertFalse(RadarMapOverlayPolicy.shouldBuildCorridorsFromOverpassWalk())
        assertFalse(RadarMapOverlayPolicy.shouldDrawLegacySectorOverlays())
        assertFalse(RadarMapOverlayPolicy.shouldFetchRoadGeometryForMapDisplay())
    }
}
