package fr.geoking.gaston.auto.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLibreAaCameraPolicyTest {

    @Test
    fun firstCamera_isInstantMove() {
        val d = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = true,
            firstCameraApplied = false,
            movedMeters = 100.0,
            bearingDeltaDeg = 90f,
        )
        assertFalse(d.animate)
        assertEquals(0.0, d.tiltDegrees, 0.0)
    }

    @Test
    fun subsequentMove_eases() {
        val d = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = false,
            firstCameraApplied = true,
            movedMeters = 10.0,
            bearingDeltaDeg = 0f,
        )
        assertTrue(d.animate)
        assertEquals(MapLibreAaCameraPolicy.EASE_DURATION_MS, d.durationMs)
    }

    @Test
    fun bearingOnly_shortEase() {
        val d = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = false,
            firstCameraApplied = true,
            movedMeters = 0.0,
            bearingDeltaDeg = 20f,
        )
        assertTrue(d.animate)
        assertEquals(MapLibreAaCameraPolicy.BEARING_ONLY_EASE_MS, d.durationMs)
    }

    @Test
    fun stationaryNoisyHeading_skipsUpdate() {
        val d = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = false,
            firstCameraApplied = true,
            movedMeters = 0.2,
            bearingDeltaDeg = 1f,
        )
        assertFalse(d.animate)
    }

    @Test
    fun shortestBearing_crossesZero() {
        assertEquals(-20f, MapLibreAaCameraPolicy.shortestBearingDelta(350f, 330f), 0.01f)
        assertEquals(20f, MapLibreAaCameraPolicy.shortestBearingDelta(10f, 30f), 0.01f)
        assertEquals(10f, MapLibreAaCameraPolicy.shortestBearingDelta(355f, 5f), 0.01f)
    }

    @Test
    fun flat2d_alwaysZeroTilt() {
        val d = MapLibreAaCameraPolicy.decide(false, true, 50.0, 40f)
        assertEquals(0.0, d.tiltDegrees, 0.0)
    }
}
