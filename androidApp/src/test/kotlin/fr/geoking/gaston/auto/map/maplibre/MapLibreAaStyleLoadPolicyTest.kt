package fr.geoking.gaston.auto.map.maplibre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLibreAaStyleLoadPolicyTest {

    @Test
    fun firstFailureWithoutCache_retriesWithBackoff() {
        val d = MapLibreAaStyleLoadPolicy.decide(attemptZeroBased = 0, styleAlreadyLoaded = false)
        assertEquals(MapLibreAaStyleLoadPolicy.Action.Retry, d.action)
        assertEquals(500L, d.retryDelayMs)
        assertEquals(1, d.nextAttempt)
    }

    @Test
    fun failureWithCachedStyle_keepsStyleAndRetries() {
        val d = MapLibreAaStyleLoadPolicy.decide(attemptZeroBased = 1, styleAlreadyLoaded = true)
        assertEquals(MapLibreAaStyleLoadPolicy.Action.KeepCachedStyle, d.action)
        assertTrue(d.retryDelayMs > 0L)
    }

    @Test
    fun exhaustedAttempts_sessionFallbackOnly() {
        val d = MapLibreAaStyleLoadPolicy.decide(
            attemptZeroBased = MapLibreAaStyleLoadPolicy.MAX_ATTEMPTS,
            styleAlreadyLoaded = false,
        )
        assertEquals(MapLibreAaStyleLoadPolicy.Action.SessionFallback, d.action)
    }

    @Test
    fun neverPersistsRaster() {
        assertFalse(MapLibreAaStyleLoadPolicy.shouldPersistRasterFallback())
    }

    @Test
    fun backoff_isBoundedAndMonotonic() {
        val delays = (0 until MapLibreAaStyleLoadPolicy.MAX_ATTEMPTS).map {
            MapLibreAaStyleLoadPolicy.backoffMs(it)
        }
        assertTrue(delays.zipWithNext().all { (a, b) -> a <= b })
        assertTrue(delays.last() <= 10_000L)
    }
}
