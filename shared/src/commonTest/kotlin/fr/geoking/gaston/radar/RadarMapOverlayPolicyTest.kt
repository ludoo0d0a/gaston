package fr.geoking.gaston.radar

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadarMapOverlayPolicyTest {

    @Test
    fun radarOff_hidesCorridorsAndMapRoadFetch() {
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnMap(radarEnabled = false),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldFetchRoadGeometryForMapDisplay(radarEnabled = false),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldBuildCorridorsFromOverpassWalk(radarEnabled = false),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawLegacySectorOverlays(radarEnabled = false),
        )
    }

    @Test
    fun corridorsVisibleWhenRadarOn_withoutDebugGate() {
        assertTrue(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnMap(radarEnabled = true),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnMap(radarEnabled = false),
        )
    }

    @Test
    fun phoneMapCorridorsRequireAmenityAndFlag() {
        assertTrue(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
                radarAmenitySelected = true,
                radarEnabled = true,
            ),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
                radarAmenitySelected = false,
                radarEnabled = true,
            ),
            "Zone de danger amenity off → no phone corridors",
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnPhoneMap(
                radarAmenitySelected = true,
                radarEnabled = false,
            ),
            "FeatureFlag.RADAR off → no phone corridors",
        )
    }

    @Test
    fun legacySectorOverlaysNeverDrawnOnMap() {
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawLegacySectorOverlays(radarEnabled = true),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawLegacySectorOverlays(radarEnabled = false),
        )
    }

    @Test
    fun denseRoadVectorAndOverpassWalkNeverUsed() {
        assertFalse(RadarMapOverlayPolicy.shouldDrawRoadVectorLayer(radarEnabled = true, radarDebug = true))
        assertFalse(RadarMapOverlayPolicy.shouldFetchRoadGeometryForMapDisplay(radarEnabled = true))
        assertFalse(RadarMapOverlayPolicy.shouldBuildCorridorsFromOverpassWalk(radarEnabled = true))
    }
}
