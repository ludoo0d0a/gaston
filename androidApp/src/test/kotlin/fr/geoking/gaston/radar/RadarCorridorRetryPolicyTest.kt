package fr.geoking.gaston.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarCorridorRetryPolicyTest {

    private var nowMs = 1_000_000L
    private val policy = RadarCorridorRetryPolicy(clockMs = { nowMs })

    @Test
    fun progressiveBackoff_spacesRetriesUpToCap() {
        assertEquals(8_000L, RadarCorridorRetryPolicy.backoffMs(1))
        assertEquals(16_000L, RadarCorridorRetryPolicy.backoffMs(2))
        assertEquals(32_000L, RadarCorridorRetryPolicy.backoffMs(3))
        assertEquals(64_000L, RadarCorridorRetryPolicy.backoffMs(4))
        assertEquals(128_000L, RadarCorridorRetryPolicy.backoffMs(5))
        assertEquals(180_000L, RadarCorridorRetryPolicy.backoffMs(6))
        assertEquals(180_000L, RadarCorridorRetryPolicy.backoffMs(10))

        val delay1 = policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "timeout",
            lat = 48.85,
            lon = 2.35,
        )
        assertEquals(8_000L, delay1)
        assertEquals(
            RadarCorridorRetryPolicy.Gate.BlockedBackoff(8_000L),
            policy.gate(48.85, 2.35),
        )

        nowMs += 7_999L
        assertTrue(policy.gate(48.851, 2.351) is RadarCorridorRetryPolicy.Gate.BlockedBackoff)

        nowMs += 1L
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.85, 2.35))

        assertTrue(policy.tryBeginFetch())
        policy.endFetch()
        val delay2 = policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "HTTP 503",
            lat = 48.85,
            lon = 2.35,
        )
        assertEquals(16_000L, delay2)
    }

    @Test
    fun retryAfter_overridesShorterBackoff() {
        val delay = policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "HTTP 429: slow down retry-after:45",
            lat = 48.85,
            lon = 2.35,
        )
        assertEquals(45_000L, delay)
        assertEquals(45_000L, policy.remainingBackoffMs())
    }

    @Test
    fun mapMoveWithinArea_doesNotBypassBackoff() {
        policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "network_error",
            lat = 48.85,
            lon = 2.35,
        )
        // ~0.7 km away — above store MIN_MOVE_KM but still inside NEW_AREA_KM
        val nearby = policy.gate(48.856, 2.35)
        assertTrue(nearby is RadarCorridorRetryPolicy.Gate.BlockedBackoff)
    }

    @Test
    fun moveToUnloadedArea_resetsTransientSpacing() {
        policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "timeout",
            lat = 48.85,
            lon = 2.35,
        )
        // ~5+ km north — new unloaded area
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.90, 2.35))
        assertEquals(0, policy.consecutiveFailures())
        assertEquals(0L, policy.remainingBackoffMs())
    }

    @Test
    fun success_resetsBackoffAndPermanent() {
        policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "timeout",
            lat = 48.85,
            lon = 2.35,
        )
        policy.onSuccess()
        assertEquals(0, policy.consecutiveFailures())
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.85, 2.35))
    }

    @Test
    fun networkRestored_resetsTransientOnly() {
        policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Transient,
            "unable to resolve host",
            lat = 48.85,
            lon = 2.35,
        )
        policy.onNetworkRestored()
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.85, 2.35))

        policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Permanent,
            "HTTP 401: unauthorized",
            lat = 48.85,
            lon = 2.35,
        )
        policy.onNetworkRestored()
        assertTrue(policy.isPermanentStop())
        assertEquals(RadarCorridorRetryPolicy.Gate.BlockedPermanent, policy.gate(48.85, 2.35))
    }

    @Test
    fun unauthorized_stopsAutoRetryUntilManual() {
        assertEquals(
            RadarCorridorRetryPolicy.Kind.Permanent,
            policy.classify("tile u09t: HTTP 401: unauthorized"),
        )
        assertEquals(
            RadarCorridorRetryPolicy.Kind.Permanent,
            policy.classify("tiles_api_unconfigured"),
        )

        val delay = policy.onFailure(
            RadarCorridorRetryPolicy.Kind.Permanent,
            "HTTP 403: forbidden",
            lat = 48.85,
            lon = 2.35,
        )
        assertEquals(RadarCorridorRetryPolicy.NO_AUTO_RETRY, delay)
        assertTrue(policy.isPermanentStop())
        assertEquals(RadarCorridorRetryPolicy.Gate.BlockedPermanent, policy.gate(48.85, 2.35))

        // Small map move must not reopen permanent stop
        assertEquals(RadarCorridorRetryPolicy.Gate.BlockedPermanent, policy.gate(48.856, 2.35))

        policy.allowManualRetry()
        assertFalse(policy.isPermanentStop())
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.85, 2.35))
    }

    @Test
    fun singleInFlight_blocksParallelFetch() {
        assertTrue(policy.tryBeginFetch())
        assertFalse(policy.tryBeginFetch())
        assertEquals(RadarCorridorRetryPolicy.Gate.BlockedInFlight, policy.gate(48.85, 2.35))
        policy.endFetch()
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.85, 2.35))
        assertTrue(policy.tryBeginFetch())
        policy.endFetch()
    }

    @Test
    fun background_blocksFetch() {
        policy.setAppInForeground(false)
        assertEquals(RadarCorridorRetryPolicy.Gate.BlockedBackground, policy.gate(48.85, 2.35))
        policy.setAppInForeground(true)
        assertEquals(RadarCorridorRetryPolicy.Gate.Allowed, policy.gate(48.85, 2.35))
    }

    @Test
    fun parseRetryAfter_fromTaggedAndCooldownText() {
        assertEquals(
            30_000L,
            RadarCorridorRetryPolicy.parseRetryAfterMs("HTTP 429 retry-after:30"),
        )
        assertEquals(
            59_000L,
            RadarCorridorRetryPolicy.parseRetryAfterMs(
                "Rate limit active for api.example (cooldown 59 s remaining)",
            ),
        )
        assertEquals(
            12_000L,
            RadarCorridorRetryPolicy.parseRetryAfterMs("try again in 12 seconds"),
        )
        assertEquals(null, RadarCorridorRetryPolicy.parseRetryAfterMs("HTTP 500 oops"))
    }
}
