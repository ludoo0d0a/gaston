package fr.geoking.gaston.poi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapVisiblePoiSyncTest {

    private fun viewport(
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double,
        zoom: Float = 14f,
    ) = MapViewport(
        zoom = zoom,
        mapWidthPx = 1080,
        mapHeightPx = 1920,
        minLat = minLat,
        maxLat = maxLat,
        minLng = minLng,
        maxLng = maxLng,
    )

    @Test
    fun expand_padsEachSideByMarginFraction() {
        val visible = viewport(48.85, 48.87, 2.34, 2.36)
        val padded = MapVisiblePoiSync.expand(visible, marginFraction = 0.5)
        // span lat=0.02 → pad 0.01 each side
        assertEquals(48.84, padded.minLat!!, 1e-9)
        assertEquals(48.88, padded.maxLat!!, 1e-9)
        assertEquals(2.33, padded.minLng!!, 1e-9)
        assertEquals(2.37, padded.maxLng!!, 1e-9)
        assertEquals(visible.zoom, padded.zoom)
    }

    @Test
    fun covers_trueWhenInnerInsideOuter() {
        val outer = viewport(48.80, 48.90, 2.30, 2.40)
        val inner = viewport(48.84, 48.86, 2.34, 2.36)
        assertTrue(MapVisiblePoiSync.covers(outer, inner))
    }

    @Test
    fun covers_falseWhenInnerExtendsPastOuter() {
        val outer = viewport(48.80, 48.90, 2.30, 2.40)
        val inner = viewport(48.79, 48.86, 2.34, 2.36)
        assertFalse(MapVisiblePoiSync.covers(outer, inner))
    }

    @Test
    fun shouldRefresh_firstSyncAlways() {
        val visible = viewport(48.85, 48.87, 2.34, 2.36)
        assertTrue(MapVisiblePoiSync.shouldRefreshSyncedViewport(null, visible))
    }

    @Test
    fun shouldRefresh_falseWhenVisibleStillInsidePadded() {
        val visible = viewport(48.85, 48.87, 2.34, 2.36, zoom = 14f)
        val padded = MapVisiblePoiSync.expand(visible)
        val slightlyMoved = viewport(48.851, 48.871, 2.341, 2.361, zoom = 14.1f)
        assertFalse(MapVisiblePoiSync.shouldRefreshSyncedViewport(padded, slightlyMoved))
    }

    @Test
    fun shouldRefresh_trueWhenZoomJumps() {
        val visible = viewport(48.85, 48.87, 2.34, 2.36, zoom = 14f)
        val padded = MapVisiblePoiSync.expand(visible)
        val zoomed = visible.copy(zoom = 15f)
        assertTrue(MapVisiblePoiSync.shouldRefreshSyncedViewport(padded, zoomed))
    }

    @Test
    fun shouldRefresh_trueWhenPannedOutsidePad() {
        val visible = viewport(48.85, 48.87, 2.34, 2.36, zoom = 14f)
        val padded = MapVisiblePoiSync.expand(visible, marginFraction = 0.1)
        val far = viewport(49.00, 49.02, 2.50, 2.52, zoom = 14f)
        assertTrue(MapVisiblePoiSync.shouldRefreshSyncedViewport(padded, far))
    }

    @Test
    fun filterPoisByViewport_withExpandedBoundsIncludesEdgeBuffer() {
        val visible = calculateBoundsFromMapViewport(48.86, 2.35, 14f, 800, 1200)
        val padded = MapVisiblePoiSync.expand(visible, marginFraction = 0.35)
        val maxLat = requireNotNull(visible.maxLat)
        val minLat = requireNotNull(visible.minLat)
        val minLng = requireNotNull(visible.minLng)
        val maxLng = requireNotNull(visible.maxLng)
        val edgeLat = maxLat + (maxLat - minLat) * 0.2
        val edgeLng = (minLng + maxLng) / 2
        assertFalse(visible.contains(edgeLat, edgeLng))
        assertTrue(padded.contains(edgeLat, edgeLng))
    }
}
