package fr.geoking.gaston.ui.map.maplibre

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLibreOverlaySyncTest {

    @Test
    fun shouldApplyOverlays_falseUntilFirstStyleLoad() {
        assertFalse(MapLibreOverlaySync.shouldApplyOverlays(0))
        assertTrue(MapLibreOverlaySync.shouldApplyOverlays(1))
        assertTrue(MapLibreOverlaySync.shouldApplyOverlays(2))
    }

    @Test
    fun needsResyncAfterStyleLoad_whenEpochAdvances() {
        assertFalse(MapLibreOverlaySync.needsResyncAfterStyleLoad(styleEpoch = 0, previousSyncedEpoch = 0))
        assertTrue(MapLibreOverlaySync.needsResyncAfterStyleLoad(styleEpoch = 1, previousSyncedEpoch = 0))
        assertFalse(MapLibreOverlaySync.needsResyncAfterStyleLoad(styleEpoch = 1, previousSyncedEpoch = 1))
        assertTrue(MapLibreOverlaySync.needsResyncAfterStyleLoad(styleEpoch = 2, previousSyncedEpoch = 1))
    }
}
