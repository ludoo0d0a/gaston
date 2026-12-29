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
    fun subsequentMove_easesWithInterval() {
        val d = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = false,
            firstCameraApplied = true,
            movedMeters = 10.0,
            bearingDeltaDeg = 0f,
            fixIntervalMs = 1_000L,
        )
        assertTrue(d.animate)
        assertEquals(1_000, d.durationMs)
    }

    @Test
    fun bearingOnly_sameIntervalDuration() {
        val d = MapLibreAaCameraPolicy.decide(
            styleJustLoaded = false,
            firstCameraApplied = true,
            movedMeters = 0.0,
            bearingDeltaDeg = 20f,
            fixIntervalMs = 800L,
        )
        assertTrue(d.animate)
        assertEquals(800, d.durationMs)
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
    fun easeDuration_clampsBurstAndDroppedFixes() {
        assertEquals(
            MapLibreAaCameraPolicy.MIN_EASE_MS,
            MapLibreAaCameraPolicy.easeDurationMs(40L),
        )
        assertEquals(
            MapLibreAaCameraPolicy.MAX_EASE_MS,
            MapLibreAaCameraPolicy.easeDurationMs(5_000L),
        )
        assertEquals(1_000, MapLibreAaCameraPolicy.easeDurationMs(1_000L))
    }

    @Test
    fun smoothBearing_shortestPathAcrossZero() {
        val smoothed = MapLibreAaCameraPolicy.smoothBearing(
            current = 350f,
            target = 20f,
            alpha = 0.5f,
        )
        // Halfway along +30° → 5°.
        assertEquals(5f, smoothed, 0.01f)
    }

    @Test
    fun standstill_fromSpeedOrTinyMove() {
        assertTrue(MapLibreAaCameraPolicy.isStandstill(0.2f, 50.0))
        assertTrue(MapLibreAaCameraPolicy.isStandstill(null, 0.2))
        assertFalse(MapLibreAaCameraPolicy.isStandstill(5f, 20.0))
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
