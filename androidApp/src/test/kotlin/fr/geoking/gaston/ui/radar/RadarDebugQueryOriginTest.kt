package fr.geoking.gaston.ui.radar

import fr.geoking.gaston.ui.map.LastMapCameraStore
import fr.geoking.gaston.ui.map.MapCameraSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RadarDebugQueryOriginTest {

    @Before
    fun clearStore() {
        LastMapCameraStore.clear()
    }

    @Test
    fun prefersExplicitMapCameraOverGps() {
        LastMapCameraStore.update(MapCameraSample(49.1, 6.1, 12f), 1080, 1920)
        val q = resolveRadarDebugQuery(
            mapCamera = MapCameraSample(48.8566, 2.3522, 13f),
            gpsLat = 45.0,
            gpsLon = 5.0,
        )
        assertNotNull(q)
        assertEquals("map", q!!.source)
        assertEquals(48.8566, q.lat, 1e-6)
        assertEquals(2.3522, q.lon, 1e-6)
        assertEquals(13f, q.zoom)
        assertTrue(q.radiusKm in 3.0..50.0)
    }

    @Test
    fun usesLastMapCameraStoreWhenNoExplicitCamera() {
        LastMapCameraStore.update(MapCameraSample(48.86, 2.35, 14f), 1080, 1920)
        val q = resolveRadarDebugQuery(
            mapCamera = null,
            gpsLat = 45.0,
            gpsLon = 5.0,
        )
        assertNotNull(q)
        assertEquals("map", q!!.source)
        assertEquals(48.86, q.lat, 1e-6)
        assertEquals(14f, q.zoom)
    }

    @Test
    fun fallsBackToGpsWhenNoMapCamera() {
        val q = resolveRadarDebugQuery(
            mapCamera = null,
            gpsLat = 45.764,
            gpsLon = 4.8357,
        )
        assertNotNull(q)
        assertEquals("gps", q!!.source)
        assertEquals(45.764, q.lat, 1e-6)
        assertEquals(4.8357, q.lon, 1e-6)
        assertNull(q.zoom)
        assertEquals(25.0, q.radiusKm, 0.0)
    }

    @Test
    fun returnsNullWithoutMapOrGps() {
        assertNull(resolveRadarDebugQuery(mapCamera = null, gpsLat = null, gpsLon = null))
    }

    @Test
    fun higherZoomYieldsSmallerRadius() {
        val wide = MapCameraSample(48.85, 2.35, 10f)
        val tight = MapCameraSample(48.85, 2.35, 15f)
        LastMapCameraStore.update(wide, 1080, 1920)
        val rWide = LastMapCameraStore.radiusKm(wide)
        LastMapCameraStore.update(tight, 1080, 1920)
        val rTight = LastMapCameraStore.radiusKm(tight)
        assertTrue("zoom 15 ($rTight) should be < zoom 10 ($rWide)", rTight < rWide)
    }

    @Test
    fun fallbackCameraPrefersExplicitThenStore() {
        assertNull(resolveRadarDebugFallbackCamera(null))
        LastMapCameraStore.update(MapCameraSample(48.86, 2.35, 14f), 1080, 1920)
        val fromStore = resolveRadarDebugFallbackCamera(null)
        assertEquals(48.86, fromStore!!.centerLat, 1e-6)
        val explicit = MapCameraSample(45.0, 5.0, 11f)
        assertEquals(explicit, resolveRadarDebugFallbackCamera(explicit))
    }

    @Test
    fun gpsCenterPreservesFallbackZoomOrDefault() {
        val withZoom = radarDebugCameraFromGps(
            gpsLat = 49.12,
            gpsLon = 6.18,
            fallbackCamera = MapCameraSample(48.0, 2.0, 14.5f),
        )
        assertEquals(49.12, withZoom.centerLat, 1e-6)
        assertEquals(6.18, withZoom.centerLon, 1e-6)
        assertEquals(14.5f, withZoom.zoom)

        val noFallback = radarDebugCameraFromGps(
            gpsLat = 49.12,
            gpsLon = 6.18,
            fallbackCamera = null,
        )
        assertEquals(RADAR_DEBUG_DEFAULT_ZOOM, noFallback.zoom)
    }

    @Test
    fun appliesGpsCenterOnlyOnceBeforeManualPan() {
        assertTrue(
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = true,
                alreadyAppliedGpsCenter = false,
                userHasMovedCamera = false,
            ),
        )
        assertFalse(
            "already centered — do not re-apply",
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = true,
                alreadyAppliedGpsCenter = true,
                userHasMovedCamera = false,
            ),
        )
        assertFalse(
            "user panned — do not fight the camera",
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = true,
                alreadyAppliedGpsCenter = false,
                userHasMovedCamera = true,
            ),
        )
        assertFalse(
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = false,
                alreadyAppliedGpsCenter = false,
                userHasMovedCamera = false,
            ),
        )
    }

    @Test
    fun gpsInitialCenterThenQueryUsesMapSourceWithZoomRadius() {
        LastMapCameraStore.update(MapCameraSample(48.86, 2.35, 14f), 1080, 1920)
        val fallback = resolveRadarDebugFallbackCamera(null)
        assertTrue(
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = true,
                alreadyAppliedGpsCenter = false,
                userHasMovedCamera = false,
            ),
        )
        val centered = radarDebugCameraFromGps(49.119, 6.175, fallback)
        val q = resolveRadarDebugQuery(
            mapCamera = centered,
            gpsLat = 49.119,
            gpsLon = 6.175,
        )
        assertNotNull(q)
        assertEquals("map", q!!.source)
        assertEquals(49.119, q.lat, 1e-6)
        assertEquals(14f, q.zoom)
        assertTrue(q.radiusKm in 3.0..50.0)

        assertFalse(
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = true,
                alreadyAppliedGpsCenter = true,
                userHasMovedCamera = false,
            ),
        )
    }

    @Test
    fun afterManualPanKeepsMapCameraAndIgnoresLaterGps() {
        val userCamera = MapCameraSample(48.8566, 2.3522, 13f)
        assertFalse(
            shouldApplyRadarDebugGpsCenter(
                hasGpsFix = true,
                alreadyAppliedGpsCenter = false,
                userHasMovedCamera = true,
            ),
        )
        val q = resolveRadarDebugQuery(
            mapCamera = userCamera,
            gpsLat = 45.0,
            gpsLon = 5.0,
        )
        assertEquals("map", q!!.source)
        assertEquals(48.8566, q.lat, 1e-6)
        assertEquals(2.3522, q.lon, 1e-6)
    }
}
