package fr.geoking.gaston.radar

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadarMapOverlayPolicyTest {

    @Test
    fun radarOff_hidesCorridorsAndMapRoadFetch() {
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnMap(
                radarEnabled = false,
                radarDebug = true,
            ),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldFetchRoadGeometryForMapDisplay(radarEnabled = false),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldBuildCorridorsFromOverpassWalk(radarEnabled = false),
        )
    }

    @Test
    fun corridorsVisibleOnlyWhenRadarAndDebugOn() {
        assertTrue(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnMap(
                radarEnabled = true,
                radarDebug = true,
            ),
        )
        assertFalse(
            RadarMapOverlayPolicy.shouldDrawCorridorsOnMap(
                radarEnabled = true,
                radarDebug = false,
            ),
        )
    }

    @Test
    fun denseRoadVectorAndOverpassWalkNeverUsed() {
        assertFalse(RadarMapOverlayPolicy.shouldDrawRoadVectorLayer(radarEnabled = true, radarDebug = true))
        assertFalse(RadarMapOverlayPolicy.shouldFetchRoadGeometryForMapDisplay(radarEnabled = true))
        assertFalse(RadarMapOverlayPolicy.shouldBuildCorridorsFromOverpassWalk(radarEnabled = true))
    }
}
