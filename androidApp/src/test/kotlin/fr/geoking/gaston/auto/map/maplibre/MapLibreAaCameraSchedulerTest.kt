package fr.geoking.gaston.auto.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLibreAaCameraSchedulerTest {

    @Test
    fun firstFix_isInstant() {
        var now = 1_000L
        val scheduler = MapLibreAaCameraScheduler { now }
        val out = scheduler.onFix(
            MapLibreAaCameraScheduler.Input(
                lat = 48.85,
                lon = 2.35,
                zoom = 14,
                rawBearingDegrees = 90f,
                speedMps = 10f,
            ),
        )
        assertTrue(out.apply)
        assertFalse(out.animate)
        assertEquals(0, out.durationMs)
    }

    @Test
    fun evenOneSecondFixes_easeMatchesInterval() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        scheduler.onFix(fix(48.8500, 2.3500, 90f, speed = 12f))
        now = 1_000L
        val second = scheduler.onFix(fix(48.8502, 2.3502, 95f, speed = 12f))
        assertTrue(second.apply)
        assertTrue(second.animate)
        assertEquals(1_000, second.durationMs)
        assertEquals(1_000L, scheduler.lastMeasuredIntervalMs())
    }

    @Test
    fun unevenIntervals_andDroppedFix_clampDuration() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        scheduler.onFix(fix(48.8500, 2.3500, 10f, speed = 15f))

        now = 700L
        val shortGap = scheduler.onFix(fix(48.8503, 2.3503, 20f, speed = 15f))
        assertEquals(700, shortGap.durationMs)

        // Dropped fix: 3.5 s gap → clamp to MAX_EASE_MS
        now = 700L + 3_500L
        val afterDrop = scheduler.onFix(fix(48.8510, 2.3510, 30f, speed = 15f))
        assertTrue(afterDrop.animate)
        assertEquals(MapLibreAaCameraPolicy.MAX_EASE_MS, afterDrop.durationMs)
        assertEquals(3_500L, scheduler.lastMeasuredIntervalMs())
    }

    @Test
    fun burstFixes_clampToMinEase() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        scheduler.onFix(fix(48.85, 2.35, 0f, speed = 20f))
        now = 50L
        val burst = scheduler.onFix(fix(48.8505, 2.3505, 5f, speed = 20f))
        assertEquals(MapLibreAaCameraPolicy.MIN_EASE_MS, burst.durationMs)
    }

    @Test
    fun standstill_holdsBearingDespiteGpsNoise() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        val first = scheduler.onFix(fix(48.85, 2.35, 80f, speed = 0.2f))
        assertEquals(80f, first.bearingDegrees, 0.01f)

        now = 1_000L
        val noisy = scheduler.onFix(fix(48.85, 2.35, 140f, speed = 0.1f))
        assertFalse(noisy.apply)
        assertEquals(80f, noisy.bearingDegrees, 0.01f)
    }

    @Test
    fun bearingSmooth_usesShortestPathAcrossZero() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        scheduler.onFix(fix(48.85, 2.35, 350f, speed = 10f))
        now = 1_000L
        // Move enough to animate; course crosses 0° toward 20°.
        val crossed = scheduler.onFix(fix(48.8510, 2.3510, 20f, speed = 10f))
        assertTrue(crossed.apply)
        // Smoothed toward 20° from 350° via +30° path, not -330°.
        assertTrue(crossed.bearingDegrees > 350f || crossed.bearingDegrees < 30f)
        val delta = MapLibreAaCameraPolicy.shortestBearingDelta(350f, crossed.bearingDegrees)
        assertTrue(delta in 0f..30f)
    }

    @Test
    fun oneCoordinatedUpdate_includesZoomBearingAndPosition() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        scheduler.onFix(fix(48.85, 2.35, 0f, zoom = 13, speed = 8f))
        now = 1_000L
        val out = scheduler.onFix(fix(48.852, 2.352, 45f, zoom = 14, speed = 8f))
        assertTrue(out.apply)
        assertEquals(14, out.zoom)
        assertEquals(48.852, out.lat, 0.0001)
        assertTrue(out.bearingDegrees > 0f)
        assertEquals(1_000, out.durationMs)
    }

    @Test
    fun styleLoaded_resetsToInstantWithoutConsumingFixClock() {
        var now = 5_000L
        val scheduler = MapLibreAaCameraScheduler { now }
        val style = scheduler.onStyleLoaded(48.85, 2.35, 14, 90f)
        assertFalse(style.animate)
        assertTrue(style.apply)
        now = 6_000L
        val next = scheduler.onFix(fix(48.851, 2.351, 100f, speed = 9f))
        // First fix after style uses default interval (no prior fix timestamp from style).
        assertEquals(MapLibreAaCameraPolicy.DEFAULT_FIX_INTERVAL_MS.toInt(), next.durationMs)
    }

    @Test
    fun steadyOneHertzFixes_keepConstantDuration_forLinearMotion() {
        var now = 0L
        val scheduler = MapLibreAaCameraScheduler { now }
        scheduler.onFix(fix(48.8500, 2.3500, 0f, speed = 12f))
        val durations = mutableListOf<Int>()
        repeat(5) { i ->
            now = (i + 1) * 1_000L
            val lat = 48.8500 + (i + 1) * 0.0003
            val lon = 2.3500 + (i + 1) * 0.0003
            val out = scheduler.onFix(fix(lat, lon, 5f * (i + 1), speed = 12f))
            assertTrue(out.animate)
            durations.add(out.durationMs)
        }
        // Constant-speed linear ease between evenly spaced fixes → identical durations.
        assertTrue(durations.all { it == 1_000 })
    }

    private fun fix(
        lat: Double,
        lon: Double,
        bearing: Float,
        zoom: Int = 14,
        speed: Float?,
    ) = MapLibreAaCameraScheduler.Input(
        lat = lat,
        lon = lon,
        zoom = zoom,
        rawBearingDegrees = bearing,
        speedMps = speed,
    )
}
